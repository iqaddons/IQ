package net.iqaddons.mod.utils.pearl;

import net.iqaddons.mod.model.pearl.PearlAimSolution;
import net.iqaddons.mod.model.pearl.PearlTrajectoryType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class PearlTrajectorySolver {

    private PearlTrajectorySolver() {
    }

    public static @Nullable PearlAimSolution solve(
            @NotNull Vec3 origin,
            @NotNull Vec3 target,
            @NotNull PearlTrajectoryType type
    ) {
        return solve(origin, target, type, null, null);
    }

    public static @Nullable PearlAimSolution solve(
            @NotNull Vec3 origin,
            @NotNull Vec3 target,
            @NotNull PearlTrajectoryType type,
            boolean debug
    ) {
        return solve(origin, target, type, null, null);
    }

    public static @Nullable PearlAimSolution solve(
            @NotNull Vec3 origin,
            @NotNull Vec3 target,
            @NotNull PearlTrajectoryType type,
            @Nullable Level level,
            @Nullable Entity owner
    ) {
        return FlatPearlSolver.solveArc(origin, target, level, owner, type != PearlTrajectoryType.FLAT, true);
    }

    public static @Nullable PearlAimSolution solveFastFlat(
            @NotNull Vec3 origin,
            @NotNull Vec3 target,
            @Nullable Level level,
            @Nullable Entity owner
    ) {
        return PearlImpactProjector.solveFastFlat(origin, target, level, owner);
    }

    /** Spawn height above the feet used by the non-FLAT waypoint markers. */
    public static final double MARKER_LAUNCH_Y_OFFSET = 1.5;

    /**
     * The single source of the pearl waypoint marker direction. The marker and the aim/throw helpers all call this,
     * so a helper always aims exactly at the centre of the marker the player sees.
     *
     * @param feet     player position (feet)
     * @param target   waypoint target (pile point)
     * @param sneaking whether the player is sneaking (changes the pearl spawn height)
     */
    public static @Nullable PearlAimSolution solveWaypointMarker(
            @NotNull Vec3 feet, @NotNull Vec3 target, @NotNull PearlTrajectoryType type, boolean sneaking
    ) {
        if (type == PearlTrajectoryType.FLAT) {
            // Aim at where the server teleports the player, not at the pearl's hit point.
            PearlAimSolution landing = FlatLandingAim.solve(feet, target, sneaking);
            if (landing != null) {
                return landing;
            }
        }
        return solveForDisplay(feet.add(0.0, MARKER_LAUNCH_Y_OFFSET, 0.0), target, type);
    }

    public static @Nullable PearlAimSolution solveForDisplay(Vec3 origin, Vec3 target, PearlTrajectoryType type) {
        boolean high = type != PearlTrajectoryType.FLAT;
        PearlAimSolution preferred = FlatPearlSolver.solveArc(origin, target, null, null, high, false);
        if (preferred != null) {
            return preferred;
        }

        // At the rear edge of an area (Square flats, Slash doubles), the exact point can be just
        // outside the reachable envelope. Keep only the visual marker alive using the nearest arc.
        return FlatPearlSolver.solveNearestDisplayArc(origin, target, high);
    }

    /** Through-wall marker direction; does not authorize a throw through an obstruction. */
    public static @Nullable PearlAimSolution solveFlatForDisplay(
            @NotNull Vec3 origin, @NotNull Vec3 target, @Nullable Level level, @Nullable Entity owner,
            boolean lowestNearby
    ) {
        return FlatPearlSolver.solve(origin, target, level, owner, lowestNearby, false);
    }
}
