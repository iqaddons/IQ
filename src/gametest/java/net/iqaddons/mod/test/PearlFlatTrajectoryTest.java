package net.iqaddons.mod.gametest;

import net.iqaddons.mod.model.pearl.PearlAimSolution;
import net.iqaddons.mod.model.pearl.PearlTrajectoryType;
import net.iqaddons.mod.utils.pearl.FlatLandingAim;
import net.iqaddons.mod.utils.pearl.PearlServerLanding;
import net.iqaddons.mod.utils.pearl.PearlTrajectorySolver;
import net.minecraft.world.phys.Vec3;

/** Independent tick-by-tick landing checks; no server or graphics required. */
public final class PearlFlatTrajectoryTest {
    public static void main(String[] args) {
        int cases = 0;
        for (double range : new double[]{8, 20, 35, 50}) {
            for (int bearing = 0; bearing < 360; bearing += 15) {
                for (double height : new double[]{1.5, 0.5, 3.5}) {
                    for (double shift : new double[]{0, 0.02, 0.5, 0.237}) {
                        Vec3 target = new Vec3(-98.0 + shift, 79, -113.0 + shift);
                        double angle = Math.toRadians(bearing);
                        Vec3 origin = target.add(Math.sin(angle) * range + shift, height,
                                Math.cos(angle) * range);
                        checkLanding(origin, target, false);
                        checkLanding(origin, target, true);
                        cases += 2;
                    }
                }
            }
        }
        if (PearlTrajectorySolver.solve(new Vec3(0, 80, 0), new Vec3(500.5, 79, 0.5),
                PearlTrajectoryType.FLAT) != null) throw new AssertionError("Unreachable target accepted");
        for (PearlTrajectoryType type : PearlTrajectoryType.values()) {
            for (Vec3 target : new Vec3[]{new Vec3(-98,79,-113), new Vec3(-140.5,77,-87), new Vec3(-129.5,79,-113.5)}) {
                checkArc(new Vec3(-114.2,78.5,-69.8), target, type);
            }
        }
        int visualFallbacks = 0;
        for (Vec3 origin : new Vec3[]{
                new Vec3(-143, 78.5, -85),
                new Vec3(-145, 78.5, -80),
                new Vec3(-147, 78.5, -75)
        }) {
            for (Vec3 target : new Vec3[]{new Vec3(-98, 79, -113), new Vec3(-94, 79, -106)}) {
                PearlAimSolution normal = PearlTrajectorySolver.solve(origin, target, PearlTrajectoryType.FLAT);
                PearlAimSolution displayed = PearlTrajectorySolver.solveForDisplay(origin, target, PearlTrajectoryType.FLAT);
                if (displayed == null) throw new AssertionError("Square fallback did not render: " + origin + " -> " + target);
                if (normal == null) {
                    Vec3 horizontalTarget = new Vec3(target.x - origin.x, 0, target.z - origin.z).normalize();
                    Vec3 horizontalAim = new Vec3(displayed.direction().x, 0, displayed.direction().z).normalize();
                    if (horizontalAim.distanceToSqr(horizontalTarget) > 1.0E-12)
                        throw new AssertionError("Visual fallback points beside the pile");
                    visualFallbacks++;
                } else {
                    assertExactTarget(origin, target, displayed);
                }
            }
        }
        if (visualFallbacks == 0) throw new AssertionError("Square fallback cases did not exercise the visual-only path");
        int doubleFallbacks = 0;
        Vec3 doubleXCannon = new Vec3(-129.5, 79, -113.5);
        for (double y : new double[]{78.5, 79.5, 80.5}) for (double z = -92; z <= -62; z += 1) {
            for (double x = -124; x <= -105; x += 1) {
                Vec3 origin = new Vec3(x, y, z);
                PearlAimSolution normal = PearlTrajectorySolver.solve(origin, doubleXCannon, PearlTrajectoryType.DOUBLE_HIGH);
                PearlAimSolution displayed = PearlTrajectorySolver.solveForDisplay(origin, doubleXCannon, PearlTrajectoryType.DOUBLE_HIGH);
                if (displayed == null) throw new AssertionError("Slash double fallback did not render: " + origin);
                Vec3 direction = displayed.direction();
                if (direction.y <= Math.hypot(direction.x, direction.z))
                    throw new AssertionError("Double fallback is not a high arc: " + origin);
                if (normal == null) {
                    Vec3 horizontalTarget = new Vec3(doubleXCannon.x - x, 0, doubleXCannon.z - z).normalize();
                    Vec3 horizontalAim = new Vec3(direction.x, 0, direction.z).normalize();
                    if (horizontalAim.distanceToSqr(horizontalTarget) > 1.0E-12)
                        throw new AssertionError("Double fallback points beside the pile");
                    doubleFallbacks++;
                } else {
                    assertExactTarget(origin, doubleXCannon, displayed);
                }
            }
        }
        if (doubleFallbacks == 0) throw new AssertionError("Slash double cases did not exercise the visual-only path");
        checkServerLandings();
        checkNoisyLandings();
        checkEtherwarpLandings();
        checkHypixelLandingSnap();
        System.out.println("PASS: " + cases + " centered FLAT landings, including fast path and sub-cache-grid movement");
    }

    /**
     * FLAT waypoint aim versus an independent 1.8 server model: spawn at eye-0.1 shifted 0.16 sideways, the thrower
     * teleports to the pearl position at the start of the tick that crosses the pile surface.
     */
    private static void checkServerLandings() {
        Vec3 x = new Vec3(-106, 79, -113), xc = new Vec3(-110, 79, -106), slash = new Vec3(-98, 79, -99);
        Vec3 equals = new Vec3(-106, 79, -99), triangle = new Vec3(-94, 79, -106), shop = new Vec3(-98, 79, -113);
        Object[][] spots = {
                {new Vec3(-135, 77, -139), new Vec3[]{x}},
                {new Vec3(-131, 78, -115), new Vec3[]{xc}},
                {new Vec3(-141, 78, -91), new Vec3[]{x, xc, equals, slash, triangle, shop}},
                {new Vec3(-114, 77, -69), new Vec3[]{slash}},
                {new Vec3(-66, 76, -87), new Vec3[]{equals}},
                {new Vec3(-68, 77, -123), new Vec3[]{triangle}},
                {new Vec3(-86, 78, -129), new Vec3[]{shop}},
        };
        int total = 0, onPile = 0, oldOnPile = 0;
        double errorSum = 0;
        for (Object[] spot : spots) {
            Vec3 stand = (Vec3) spot[0];
            for (double ox = -2; ox <= 2.001; ox += 0.5) {
                for (double oz = -2; oz <= 2.001; oz += 0.5) {
                    Vec3 feet = new Vec3(stand.x + 0.5 + ox, stand.y + 1, stand.z + 0.5 + oz);
                    for (Vec3 target : (Vec3[]) spot[1]) {
                        PearlAimSolution aim = FlatLandingAim.solve(feet, target, false);
                        if (aim == null) throw new AssertionError("No FLAT landing aim from " + feet + " to " + target);

                        // Marker must sit on the pile beacon: horizontal aim straight at the pile from the player.
                        Vec3 aimFlat = new Vec3(aim.direction().x, 0, aim.direction().z).normalize();
                        Vec3 pileFlat = new Vec3(target.x - feet.x, 0, target.z - feet.z).normalize();
                        if (aimFlat.distanceToSqr(pileFlat) > 1.0E-10)
                            throw new AssertionError("FLAT marker not centred on pile: " + feet + " -> " + target);

                        double error = serverLandingError(feet, target, aim.direction());
                        if (error > 1.0) throw new AssertionError("FLAT landing " + error + " blocks off: " + feet + " -> " + target);
                        errorSum += error;
                        if (landsOnPileBlock(feet, target, aim.direction())) onPile++;
                        PearlAimSolution old = PearlTrajectorySolver.solveForDisplay(feet.add(0, 1.5, 0), target, PearlTrajectoryType.FLAT);
                        if (old != null && landsOnPileBlock(feet, target, old.direction())) oldOnPile++;
                        total++;
                    }
                }
            }
        }
        double mean = errorSum / total;
        // Hypixel snaps to the centre of the pre-impact block; the pile point is the corner of four blocks.
        if (onPile * 100 < total * 97) throw new AssertionError("FLAT landings off the pile blocks: " + onPile + "/" + total);
        System.out.printf("PASS: FLAT server landings mean=%.3f, on the 4 pile blocks %d/%d (exact-hit aim: %d)%n",
                mean, onPile, total, oldOnPile);
    }

    /**
     * Hypixel adds Gaussian noise (sigma 0.0075 per axis) to the pearl heading, measured from spawn packets. The FLAT
     * aim must give a better pile hit chance under that noise than aiming at the exact hit point. Includes two real
     * throws from the X pile spot.
     */
    private static void checkNoisyLandings() {
        Vec3[][] cases = {
                {new Vec3(-132.5, 77, -138.5), new Vec3(-106, 79, -113)},
                {new Vec3(-134.5, 77, -138.5), new Vec3(-106, 79, -113)},
                {new Vec3(-130.5, 77.5, -138.5), new Vec3(-106, 79, -113)},
                {new Vec3(-140.3, 78, -90.7), new Vec3(-108, 79, -107)},
                {new Vec3(-117.5, 78, -102.5), new Vec3(-106, 79, -113)},
        };
        java.util.Random random = new java.util.Random(7);
        int trials = 4000;
        double newSum = 0, exactSum = 0;
        for (Vec3[] c : cases) {
            PearlAimSolution aim = FlatLandingAim.solve(c[0], c[1], false);
            PearlAimSolution exact = PearlTrajectorySolver.solveForDisplay(c[0].add(0, 1.52, 0), c[1], PearlTrajectoryType.FLAT);
            if (aim == null || exact == null) throw new AssertionError("No FLAT aim for noisy case " + c[0]);
            double newChance = noisyPileChance(c[0], c[1], aim.direction(), random, trials);
            double exactChance = noisyPileChance(c[0], c[1], exact.direction(), random, trials);
            System.out.printf("  noisy %s pitch=%.3f chance=%.3f (exact-hit aim %.3f)%n", c[0],
                    Math.toDegrees(Math.asin(-aim.direction().normalize().y)), newChance, exactChance);
            newSum += newChance;
            exactSum += exactChance;
        }
        if (newSum < exactSum) throw new AssertionError("Noisy FLAT aim worse than exact-hit aim: " + newSum + " vs " + exactSum);
        System.out.printf("PASS: noisy FLAT pile chance %.3f (exact-hit aim %.3f)%n", newSum / cases.length, exactSum / cases.length);
    }

    private static double noisyPileChance(Vec3 feet, Vec3 target, Vec3 aim, java.util.Random random, int trials) {
        float yawDeg = (float) Math.toDegrees(Math.atan2(-aim.x, aim.z));
        float pitchDeg = (float) Math.toDegrees(Math.asin(-aim.y / aim.length()));
        double yaw = yawDeg / 180.0 * Math.PI, pitch = pitchDeg / 180.0 * Math.PI;
        int hits = 0;
        for (int t = 0; t < trials; t++) {
            Vec3 pos = new Vec3(feet.x - Math.cos(yaw) * 0.16, feet.y + 1.62 - 0.1, feet.z - Math.sin(yaw) * 0.16);
            Vec3 motion = new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch))
                    .normalize()
                    .add(random.nextGaussian() * 0.0075, random.nextGaussian() * 0.0075, random.nextGaussian() * 0.0075)
                    .scale(1.5);
            for (int tick = 0; tick < 400; tick++) {
                Vec3 next = pos.add(motion);
                if (pos.y >= target.y && next.y < target.y) {
                    Vec3 snapped = PearlServerLanding.hypixelTeleport(pos);
                    if (Math.abs(Math.abs(snapped.x - target.x) - 0.5) < 1.0E-9
                            && Math.abs(Math.abs(snapped.z - target.z) - 0.5) < 1.0E-9) hits++;
                    break;
                }
                pos = next;
                motion = motion.scale(0.9900000095367432).add(0, -0.029999999329447746, 0);
            }
        }
        return (double) hits / trials;
    }

    private static boolean landsOnPileBlock(Vec3 feet, Vec3 target, Vec3 aim) {
        Vec3 landing = serverLanding(feet, target, aim);
        if (landing == null) return false;
        Vec3 snapped = PearlServerLanding.hypixelTeleport(landing);
        return Math.abs(Math.abs(snapped.x - target.x) - 0.5) < 1.0E-9
                && Math.abs(Math.abs(snapped.z - target.z) - 0.5) < 1.0E-9;
    }

    /** Etherwarp landing: server teleport point vs the old "impact block centre" estimate, on a flat pile floor. */
    private static void checkEtherwarpLandings() {
        double floor = 79.0;
        PearlServerLanding.Collider plane = (from, to) -> {
            if (from.y < floor || to.y >= floor) return null;
            double t = (from.y - floor) / (from.y - to.y);
            return from.add(to.subtract(from).scale(t));
        };
        Vec3[] piles = {new Vec3(-106, 79, -113), new Vec3(-98, 79, -99), new Vec3(-106, 79, -99), new Vec3(-94, 79, -106)};
        Vec3[] spots = {new Vec3(-135, 78, -139), new Vec3(-114, 78, -69), new Vec3(-66, 77, -87), new Vec3(-68, 78, -123)};
        int total = 0, oldFar = 0;
        double oldMax = 0;
        for (int s = 0; s < spots.length; s++) {
            for (double ox = -1.5; ox <= 1.501; ox += 0.25) {
                for (double oz = -1.5; oz <= 1.501; oz += 0.25) {
                    Vec3 feet = spots[s].add(0.5 + ox, 0, 0.5 + oz);
                    PearlAimSolution aim = FlatLandingAim.solve(feet, piles[s], false);
                    if (aim == null) continue;
                    Vec3 start = feet.add(0, 1.52, 0);
                    Vec3 velocity = aim.direction().normalize().scale(1.5);

                    Vec3 truth = null;
                    Vec3 pos = start, motion = velocity, impact = null;
                    for (int tick = 0; tick < 200 && truth == null; tick++) {
                        Vec3 next = pos.add(motion);
                        if (pos.y >= floor && next.y < floor) {
                            truth = pos;
                            impact = pos.add(next.subtract(pos).scale((pos.y - floor) / (pos.y - next.y)));
                        }
                        pos = next;
                        motion = motion.scale(0.9900000095367432).add(0, -0.029999999329447746, 0);
                    }
                    if (truth == null) throw new AssertionError("Reference pearl never landed");

                    var predicted = PearlServerLanding.predict(plane, start, velocity, 200);
                    if (predicted == null || predicted.teleport().distanceToSqr(truth) > 1.0E-18)
                        throw new AssertionError("Etherwarp landing differs from the 1.8 teleport point: " + predicted + " vs " + truth);

                    Vec3 oldGuess = new Vec3(Math.floor(impact.x) + 0.5, truth.y, Math.floor(impact.z) + 0.5);
                    double oldError = Math.hypot(oldGuess.x - truth.x, oldGuess.z - truth.z);
                    oldMax = Math.max(oldMax, oldError);
                    if (oldError > 0.3) oldFar++;
                    total++;

                    // Marker placed at camera + (target - futureEye) must reproduce the server ray direction.
                    Vec3 landing = new Vec3(truth.x, floor, truth.z);
                    Vec3 target = new Vec3(-129.5, 78.0, -114.5);
                    Vec3 futureEye = landing.add(0, 1.54, 0);
                    Vec3 camera = feet.add(0, 1.27, 0);
                    Vec3 marker = camera.add(target.subtract(futureEye));
                    Vec3 seen = marker.subtract(camera).normalize();
                    Vec3 needed = target.subtract(futureEye).normalize();
                    if (seen.distanceToSqr(needed) > 1.0E-20) throw new AssertionError("Etherwarp marker direction drift");
                }
            }
        }
        if (total == 0) throw new AssertionError("No etherwarp cases");
        Vec3 grid = PearlServerLanding.unbiasSpawnPosition(new Vec3(-110.0 + 3 / 32.0, 80.5, -100.0 - 5 / 32.0));
        if (Math.abs(grid.x - (-110.0 + 3 / 32.0 + 1 / 64.0)) > 1.0E-12)
            throw new AssertionError("1/32 spawn position not unbiased");
        Vec3 offGrid = new Vec3(-110.01, 80.5, -100.0);
        if (PearlServerLanding.unbiasSpawnPosition(offGrid) != offGrid)
            throw new AssertionError("Off-grid spawn position must stay untouched");
        System.out.printf("PASS: etherwarp landing exact on %d throws (old block-centre guess: %d >0.3 blocks, max %.2f)%n",
                total, oldFar, oldMax);
    }

    /** Real Hypixel landings (Pearl Diagnostics, 2026-11-27): predicted pre-impact point, impact point, actual feet. */
    private static void checkHypixelLandingSnap() {
        double[][] samples = {
                {-106.05080, -112.48564, -105.62989, -112.07494, -106.5, -112.5},
                {-106.35917, -113.84415, -105.58540, -113.12057, -105.5, -113.5},
                {-106.04388, -112.58873, -106.00848, -112.55666, -106.5, -112.5},
                {-106.24258, -113.64803, -106.22215, -113.63020, -106.5, -113.5},
                {-106.56421, -113.07804, -106.04721, -112.61003, -106.5, -113.5},
                {-105.75872, -112.74546, -105.23061, -112.22023, -105.5, -112.5},
                {-105.55450, -113.39068, -105.04073, -112.94969, -105.5, -113.5},
                {-97.16103, -113.30940, -97.87336, -112.71051, -97.5, -113.5},
                {-97.31629, -100.07496, -97.14622, -100.38196, -97.5, -100.5},
                {-98.35676, -98.39160, -97.82591, -99.35116, -97.5, -99.5},
                {-98.15495, -99.35050, -97.83884, -99.99256, -98.5, -99.5},
                {-97.18024, -99.88354, -96.95849, -100.28254, -97.5, -99.5},
                {-106.24176, -113.04823, -106.00083, -113.23099, -106.5, -113.5},
        };
        int preHits = 0, impactHits = 0;
        for (double[] s : samples) {
            Vec3 fromPre = PearlServerLanding.hypixelTeleport(new Vec3(s[0], 79.3, s[1]));
            Vec3 fromImpact = PearlServerLanding.hypixelTeleport(new Vec3(s[2], 79.0, s[3]));
            if (fromPre.x == s[4] && fromPre.z == s[5]) preHits++;
            if (fromImpact.x == s[4] && fromImpact.z == s[5]) impactHits++;
        }
        if (preHits < 11) throw new AssertionError("Pre-impact block snap regressed: " + preHits + "/" + samples.length);
        System.out.printf("PASS: Hypixel landing snap matches %d/%d real landings (impact block: %d)%n",
                preHits, samples.length, impactHits);
    }

    private static double serverLandingError(Vec3 feet, Vec3 target, Vec3 aim) {
        Vec3 landing = serverLanding(feet, target, aim);
        return landing == null ? Double.POSITIVE_INFINITY : Math.hypot(landing.x - target.x, landing.z - target.z);
    }

    /** Independent 1.8 server sim: pearl position at the start of the tick that crosses the target plane. */
    private static Vec3 serverLanding(Vec3 feet, Vec3 target, Vec3 aim) {
        float yawDeg = (float) Math.toDegrees(Math.atan2(-aim.x, aim.z));
        float pitchDeg = (float) Math.toDegrees(Math.asin(-aim.y / aim.length()));
        double yaw = yawDeg / 180.0 * Math.PI, pitch = pitchDeg / 180.0 * Math.PI;
        Vec3 pos = new Vec3(feet.x - Math.cos(yaw) * 0.16, feet.y + 1.62 - 0.1, feet.z - Math.sin(yaw) * 0.16);
        Vec3 motion = new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch))
                .normalize().scale(1.5);
        for (int tick = 0; tick < 400; tick++) {
            Vec3 next = pos.add(motion);
            if (pos.y >= target.y && next.y < target.y) {
                return pos;
            }
            pos = next;
            motion = motion.scale(0.9900000095367432).add(0, -0.029999999329447746, 0);
        }
        return null;
    }

    private static void assertExactTarget(Vec3 origin, Vec3 target, PearlAimSolution solution) {
        Vec3 position = origin;
        Vec3 velocity = solution.direction().scale(1.5);
        double remaining = solution.flightTicks();
        while (remaining > 1.0E-9) {
            position = position.add(velocity.scale(Math.min(1, remaining)));
            velocity = velocity.scale(0.9900000095367432).add(0, -0.029999999329447746, 0);
            remaining -= 1;
        }
        if (position.distanceToSqr(target) > 1.0E-8)
            throw new AssertionError("Visual fallback missed exact pile center");
    }

    private static void checkArc(Vec3 origin, Vec3 target, PearlTrajectoryType type) {
        var solution = PearlTrajectorySolver.solveForDisplay(origin, target, type);
        if (solution == null) throw new AssertionError("Missing arc: " + type);
        Vec3 position = origin;
        Vec3 velocity = solution.direction().scale(1.5);
        double remaining = solution.flightTicks();
        while (remaining > 1.0E-9) {
            position = position.add(velocity.scale(Math.min(1, remaining)));
            velocity = velocity.scale(0.9900000095367432).add(0, -0.029999999329447746, 0);
            remaining -= 1;
        }
        if (position.distanceToSqr(target) > 1.0E-8) throw new AssertionError("Arc missed: " + type);
        var helper = PearlTrajectorySolver.solve(origin, target, type);
        if (helper == null || helper.direction().distanceToSqr(solution.direction()) > 1.0E-12)
            throw new AssertionError("Display/helper disagree");
    }

    private static void checkLanding(Vec3 origin, Vec3 target, boolean fast) {
        PearlAimSolution solution = fast ? PearlTrajectorySolver.solveFastFlat(origin, target, null, null)
                : PearlTrajectorySolver.solve(origin, target, PearlTrajectoryType.FLAT);
        if (solution == null) throw new AssertionError("Missing reachable solution: " + origin);
        Vec3 direction = solution.direction();
        Vec3 position = origin;
        Vec3 velocity = direction.scale(1.5);
        for (int tick = 1; tick <= 96; tick++) {
            Vec3 next = position.add(velocity);
            if (position.y >= target.y && next.y <= target.y && velocity.y < 0) {
                double fraction = (target.y - position.y) / velocity.y;
                Vec3 hit = position.add(velocity.scale(fraction));
                double miss = Math.hypot(hit.x - target.x, hit.z - target.z);
                if (miss > 0.0001) throw new AssertionError("Center miss=" + miss + " origin=" + origin + " fast=" + fast);
                if (Math.abs(solution.flightTicks() - (tick - 1 + fraction)) > 0.0001)
                    throw new AssertionError("Wrong flight time");
                return;
            }
            position = next;
            velocity = velocity.scale(0.9900000095367432).add(0, -0.029999999329447746, 0);
        }
        throw new AssertionError("No descending landing");
    }
}

