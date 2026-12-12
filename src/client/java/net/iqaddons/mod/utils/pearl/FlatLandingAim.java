package net.iqaddons.mod.utils.pearl;

import net.iqaddons.mod.model.pearl.PearlAimSolution;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Display-only aim for FLAT pearl waypoints that targets where the player is teleported, not where the pearl hits.
 *
 * <p>Hypixel runs 1.8 server physics: the pearl is spawned 0.1 below the eye and 0.16 to the side, its unit heading
 * gets Gaussian noise (sigma 0.0075 per axis, confirmed from spawn packets) before being scaled to 1.5, and on impact
 * the thrower is teleported to the centre of the block holding the pearl position at the start of the impact tick.
 * The noise alone moves the landing by about a block, so no aim is a sure hit. This picks the pitch with the highest
 * chance of ending on the pile blocks under that noise. Yaw points straight at the pile so the marker lines up with
 * the pile beacon. The aim/throw helpers aim through {@link PearlTrajectorySolver#solveWaypointMarker}, so they use
 * this too.</p>
 */
public final class FlatLandingAim {

    private static final double SPEED = 1.5;
    private static final double DRAG = 0.9900000095367432;
    private static final double GRAVITY = 0.029999999329447746;
    private static final double STAND_EYE = 1.62;
    /** Hypixel spawns pearls from the modern sneaking eye (seen in spawn packets: feet + 1.27 - 0.1). */
    private static final double SNEAK_EYE = 1.27;
    private static final double SPAWN_BELOW_EYE = 0.10000000149011612;
    private static final double SPAWN_SIDE = 0.1600000023841858;
    private static final int MAX_TICKS = 300;

    /** Server heading noise per unit-vector axis (1.8 EntityThrowable inaccuracy 1.0). */
    private static final double HEADING_NOISE = 0.007499999832361937;
    private static final double PITCH_NOISE_DEGREES = Math.toDegrees(HEADING_NOISE);

    private static final double PITCH_SPAN_DEGREES = 1.5;
    private static final double PITCH_STEP_DEGREES = 0.04;
    /** Noise is integrated out to this many standard deviations. */
    private static final double NOISE_RANGE_SIGMAS = 2.5;
    /** Quadrature points per noise axis (speed and sideways); pitch noise uses the pitch grid itself. */
    private static final int SPEED_POINTS = 5;
    private static final int SIDE_POINTS = 9;
    private static final double EPSILON = 1.0E-9;

    private static final double[] SPEED_OFFSETS = sigmaOffsets(SPEED_POINTS);
    private static final double[] SPEED_WEIGHTS = gaussianWeights(SPEED_OFFSETS);
    private static final double[] SIDE_OFFSETS = sigmaOffsets(SIDE_POINTS);
    private static final double[] SIDE_WEIGHTS = gaussianWeights(SIDE_OFFSETS);

    private static final double CACHE_GRID = 64.0;
    private static final int CACHE_LIMIT = 96;
    private static final Map<Key, Result> CACHE = new LinkedHashMap<>(CACHE_LIMIT, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, Result> eldest) {
            return size() > CACHE_LIMIT;
        }
    };

    private FlatLandingAim() {
    }

    /**
     * @param feet     player position (feet)
     * @param target   pile point; its Y is treated as the landing surface
     * @param sneaking whether the server sees the player sneaking
     * @return aim direction and hit time in ticks, or null when no flat landing exists
     */
    public static @Nullable PearlAimSolution solve(@NotNull Vec3 feet, @NotNull Vec3 target, boolean sneaking) {
        Key key = Key.of(feet, target, sneaking);
        synchronized (CACHE) {
            Result cached = CACHE.get(key);
            if (cached != null) return cached.solution();
        }
        PearlAimSolution solution = compute(feet, target, sneaking);
        synchronized (CACHE) {
            CACHE.put(key, new Result(solution));
        }
        return solution;
    }

    private static @Nullable PearlAimSolution compute(Vec3 feet, Vec3 target, boolean sneaking) {
        double eyeToSpawn = (sneaking ? SNEAK_EYE : STAND_EYE) - SPAWN_BELOW_EYE;
        PearlAimSolution exact = FlatPearlSolver.solveArc(
                feet.add(0.0, eyeToSpawn, 0.0), target, null, null, false, false);
        if (exact == null) return null;

        double rangeX = target.x - feet.x;
        double rangeZ = target.z - feet.z;
        double range = Math.hypot(rangeX, rangeZ);
        if (range < 1.0E-6) return null;
        double sideX = -rangeZ / range;
        double sideZ = rangeX / range;

        Vec3 exactDir = exact.direction().normalize();
        // Yaw points straight at the pile so the marker sits on the pile beacon. The 0.16 side spawn offset moves the
        // landing 0.16 sideways, which Hypixel's block-centre snap absorbs (the pile point is a 4-block corner).
        double yaw = Math.toDegrees(Math.atan2(-exactDir.x, exactDir.z));
        double centerPitch = Math.toDegrees(Math.asin(-exactDir.y));

        // Pitch grid wide enough for every candidate plus its pitch-noise neighbourhood.
        int noiseSteps = (int) Math.ceil(NOISE_RANGE_SIGMAS * PITCH_NOISE_DEGREES / PITCH_STEP_DEGREES);
        int candidateSteps = (int) Math.round(PITCH_SPAN_DEGREES / PITCH_STEP_DEGREES);
        int half = candidateSteps + noiseSteps;
        int samples = 2 * half + 1;
        double firstPitch = centerPitch - half * PITCH_STEP_DEGREES;

        // hitChance[i]: chance of a pile block at grid pitch i, averaged over speed and sideways noise.
        double[] hitChance = new double[samples];
        for (int i = 0; i < samples; i++) {
            double pitch = firstPitch + i * PITCH_STEP_DEGREES;
            double chance = 0.0;
            for (int s = 0; s < SPEED_POINTS; s++) {
                double speed = SPEED * (1.0 + SPEED_OFFSETS[s] * HEADING_NOISE);
                Landing landing = simulate(feet, yaw, pitch, target.y, eyeToSpawn, speed);
                if (landing == null) continue;
                double sideSigma = SPEED * HEADING_NOISE * travelFactor(landing.hitTicks);
                double sideChance = 0.0;
                for (int l = 0; l < SIDE_POINTS; l++) {
                    double shift = SIDE_OFFSETS[l] * sideSigma;
                    if (onPileBlock(landing.x + sideX * shift, landing.z + sideZ * shift, target)) {
                        sideChance += SIDE_WEIGHTS[l];
                    }
                }
                chance += SPEED_WEIGHTS[s] * sideChance;
            }
            hitChance[i] = chance;
        }

        double[] pitchWeights = gaussianWeights(pitchOffsets(noiseSteps));
        double bestChance = -1.0;
        double bestDistance = Double.POSITIVE_INFINITY;
        int bestIndex = -1;
        for (int c = noiseSteps; c < samples - noiseSteps; c++) {
            double chance = 0.0;
            for (int k = -noiseSteps; k <= noiseSteps; k++) {
                chance += pitchWeights[k + noiseSteps] * hitChance[c + k];
            }
            double distance = Math.abs(c - half);
            if (chance > bestChance + EPSILON || (Math.abs(chance - bestChance) <= EPSILON && distance < bestDistance)) {
                bestChance = chance;
                bestDistance = distance;
                bestIndex = c;
            }
        }
        if (bestIndex < 0 || bestChance <= EPSILON) return null;

        double pitch = firstPitch + bestIndex * PITCH_STEP_DEGREES;
        Landing landing = simulate(feet, yaw, pitch, target.y, eyeToSpawn, SPEED);
        if (landing == null) return null;
        return new PearlAimSolution(directionOf(yaw, pitch), landing.hitTicks);
    }

    /** Hypixel snaps to the centre of the landing block; the target is a block corner or a block centre. */
    private static boolean onPileBlock(double x, double z, Vec3 target) {
        return Math.abs(Math.floor(x) + 0.5 - target.x) <= 0.5 + EPSILON
                && Math.abs(Math.floor(z) + 0.5 - target.z) <= 0.5 + EPSILON;
    }

    /** Distance factor of a velocity change after the given ticks of drag: sum of DRAG^t. */
    private static double travelFactor(double ticks) {
        return (1.0 - Math.pow(DRAG, Math.floor(ticks))) / (1.0 - DRAG);
    }

    private static double[] sigmaOffsets(int points) {
        double[] offsets = new double[points];
        for (int i = 0; i < points; i++) {
            offsets[i] = -NOISE_RANGE_SIGMAS + 2.0 * NOISE_RANGE_SIGMAS * i / (points - 1);
        }
        return offsets;
    }

    private static double[] pitchOffsets(int noiseSteps) {
        double[] offsets = new double[2 * noiseSteps + 1];
        for (int k = -noiseSteps; k <= noiseSteps; k++) {
            offsets[k + noiseSteps] = k * PITCH_STEP_DEGREES / PITCH_NOISE_DEGREES;
        }
        return offsets;
    }

    private static double[] gaussianWeights(double[] sigmaOffsets) {
        double[] weights = new double[sigmaOffsets.length];
        double sum = 0.0;
        for (int i = 0; i < weights.length; i++) {
            weights[i] = Math.exp(-0.5 * sigmaOffsets[i] * sigmaOffsets[i]);
            sum += weights[i];
        }
        for (int i = 0; i < weights.length; i++) {
            weights[i] /= sum;
        }
        return weights;
    }

    /**
     * 1.8 EntityThrowable motion: move, then drag, then gravity. Returns the pearl position at the start of the tick
     * whose movement crosses the surface plane, which is where the thrower is teleported.
     */
    private static @Nullable Landing simulate(Vec3 feet, double yawDegrees, double pitchDegrees, double surfaceY,
                                              double eyeToSpawn, double speed) {
        double yaw = Math.toRadians((float) yawDegrees);
        double pitch = Math.toRadians((float) pitchDegrees);

        double x = feet.x - Math.cos(yaw) * SPAWN_SIDE;
        double y = feet.y + eyeToSpawn;
        double z = feet.z - Math.sin(yaw) * SPAWN_SIDE;

        double vx = -Math.sin(yaw) * Math.cos(pitch);
        double vy = -Math.sin(pitch);
        double vz = Math.cos(yaw) * Math.cos(pitch);
        double norm = Math.sqrt(vx * vx + vy * vy + vz * vz);
        vx = vx / norm * speed;
        vy = vy / norm * speed;
        vz = vz / norm * speed;

        for (int tick = 0; tick < MAX_TICKS; tick++) {
            double nextY = y + vy;
            if (y >= surfaceY && nextY < surfaceY) {
                double fraction = (y - surfaceY) / (y - nextY);
                return new Landing(x, y, z, tick + fraction);
            }
            x += vx;
            y = nextY;
            z += vz;
            vx *= DRAG;
            vy = vy * DRAG - GRAVITY;
            vz *= DRAG;
        }
        return null;
    }

    private static Vec3 directionOf(double yawDegrees, double pitchDegrees) {
        double yaw = Math.toRadians(yawDegrees);
        double pitch = Math.toRadians(pitchDegrees);
        return new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
    }

    record Landing(double x, double y, double z, double hitTicks) {
    }

    private record Result(@Nullable PearlAimSolution solution) {
    }

    private record Key(long x, long y, long z, long tx, long ty, long tz, boolean sneaking) {
        static Key of(Vec3 feet, Vec3 target, boolean sneaking) {
            return new Key(
                    Math.round(feet.x * CACHE_GRID), Math.round(feet.y * CACHE_GRID), Math.round(feet.z * CACHE_GRID),
                    Math.round(target.x * CACHE_GRID), Math.round(target.y * CACHE_GRID),
                    Math.round(target.z * CACHE_GRID), sneaking
            );
        }
    }
}
