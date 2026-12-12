package net.iqaddons.mod.utils.pearl;

import net.iqaddons.mod.model.pearl.PearlAimSolution;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.jetbrains.annotations.Nullable;


/** Exact-target Kuudra arcs using a shared discrete motion model for direction and flight time. */
final class FlatPearlSolver {
    private static final double SPEED = 1.5;
    private static final double DRAG = 0.9900000095367432;
    private static final double GRAVITY = 0.029999999329447746;
    private static final int MAX_TICKS = 240;

    private FlatPearlSolver() { }

    static @Nullable PearlAimSolution solve(Vec3 origin, Vec3 target,
            @Nullable Level level, @Nullable Entity owner) {
        return solve(origin, target, level, owner, false, true);
    }

    static @Nullable PearlAimSolution solve(Vec3 origin, Vec3 target,
            @Nullable Level level, @Nullable Entity owner, boolean lowestNearby, boolean validatePath) {
        return solveArc(origin, target, level, owner, false, validatePath);
    }

    // Coordinates identify a pile, not a block to snap to. Both arcs share this exact target.
    static @Nullable PearlAimSolution solveArc(Vec3 origin, Vec3 target,
            @Nullable Level level, @Nullable Entity owner, boolean high, boolean validatePath) {
        PearlAimSolution solution = solveSurface(origin, target, high);
        if (solution == null || level == null || !validatePath) return solution;
        Vec3 position = origin;
        Vec3 velocity = solution.direction().scale(SPEED);
        double remaining = solution.flightTicks();
        while (remaining > 1.0E-9) {
            Vec3 end = position.add(velocity.scale(Math.min(1.0, remaining)));
            var hit = level.clip(new ClipContext(position, end, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, owner == null ? CollisionContext.empty() : CollisionContext.of(owner)));
            if (hit.getType() == HitResult.Type.BLOCK) {
                return hit.getLocation().distanceToSqr(target) <= 1.0E-6 ? solution : null;
            }
            position = end;
            velocity = velocity.scale(DRAG).add(0, -GRAVITY, 0);
            remaining -= 1.0;
        }
        return solution;
    }

    static @Nullable PearlAimSolution solveNearestDisplayArc(Vec3 origin, Vec3 target) {
        return solveNearestDisplayArc(origin, target, false);
    }

    static @Nullable PearlAimSolution solveNearestDisplayArc(Vec3 origin, Vec3 target, boolean high) {
        double dx = target.x - origin.x;
        double dz = target.z - origin.z;
        double horizontalDistance = Math.hypot(dx, dz);
        if (!Double.isFinite(horizontalDistance) || horizontalDistance <= 1.0E-6) return null;

        double dy = target.y - origin.y;
        double yaw = Math.atan2(dx, dz);
        double sumDrag = 0.0;
        double dragPower = 1.0;
        double gravitySum = 0.0;
        double gravitySpeed = 0.0;
        PearlAimSolution closest = null;
        double closestSpeedError = Double.POSITIVE_INFINITY;

        for (int tick = 1; tick <= MAX_TICKS; tick++) {
            sumDrag += dragPower;
            gravitySum += gravitySpeed;
            dragPower *= DRAG;
            gravitySpeed = gravitySpeed * DRAG + GRAVITY;

            double horizontalVelocity = horizontalDistance / sumDrag;
            double verticalVelocity = (dy + gravitySum) / sumDrag;
            if (high ? verticalVelocity <= horizontalVelocity : verticalVelocity > horizontalVelocity) continue;

            double requiredSpeed = Math.hypot(horizontalVelocity, verticalVelocity);
            double speedError = Math.abs(requiredSpeed - SPEED);
            if (speedError < closestSpeedError) {
                Vec3 direction = new Vec3(
                        Math.sin(yaw) * horizontalVelocity,
                        verticalVelocity,
                        Math.cos(yaw) * horizontalVelocity
                ).normalize();
                closest = new PearlAimSolution(direction, tick);
                closestSpeedError = speedError;
            }
        }
        return closest;
    }

    private static @Nullable PearlAimSolution solveSurface(Vec3 origin, Vec3 target, boolean high) {
        double dx = target.x - origin.x;
        double dz = target.z - origin.z;
        double radiusSq = dx * dx + dz * dz;
        if (!Double.isFinite(radiusSq) || radiusSq <= 1.0E-12) return null;
        double distance = Math.sqrt(radiusSq);
        double dy = target.y - origin.y;
        if (!Double.isFinite(dy)) return null;
        double yaw = Math.atan2(dx, dz);

        // At n+f ticks, displacement is v0*(sumDrag + f*dragPower) - gravitySum - f*gravitySpeed.
        // Enforcing |v0|=SPEED gives a quadratic in f. The earlier root is the low arc; the steeper root is the high arc.
        double sumDrag = 0, dragPower = 1, gravitySum = 0, gravitySpeed = 0;
        for (int n = 0; n < MAX_TICKS; n++) {
            double vertical = dy + gravitySum;
            double a = gravitySpeed * gravitySpeed - SPEED * SPEED * dragPower * dragPower;
            double b = 2 * (vertical * gravitySpeed - SPEED * SPEED * sumDrag * dragPower);
            double c = distance * distance + vertical * vertical - SPEED * SPEED * sumDrag * sumDrag;
            double discriminant = b * b - 4 * a * c;
            if (discriminant >= 0) {
                // Stable quadratic formula avoids cancellation for roots near tick boundaries.
                double q = -0.5 * (b + Math.copySign(Math.sqrt(discriminant), b));
                double first = Math.abs(a) < 1.0E-12 ? -c / b : q / a;
                double second = Math.abs(a) < 1.0E-12 || q == 0 ? Double.NaN : c / q;
                if (second < first) { double swap = first; first = second; second = swap; }
                for (int root = 0; root < 2; root++) {
                    double fraction = root == 0 ? first : second;
                    if (!Double.isFinite(fraction) || fraction < -1.0E-9 || fraction > 1 + 1.0E-9) continue;
                    fraction = Math.clamp(fraction, 0, 1);
                    double factor = sumDrag + fraction * dragPower;
                    if (factor <= 0) continue;
                    double vxz = distance / factor;
                    double vy = (vertical + fraction * gravitySpeed) / factor;
                    if (high ? vy <= vxz : vy > vxz) continue;
                    Vec3 direction = new Vec3(Math.sin(yaw) * vxz / SPEED, vy / SPEED,
                            Math.cos(yaw) * vxz / SPEED);
                    return new PearlAimSolution(direction, n + fraction);
                }
            }
            sumDrag += dragPower;
            gravitySum += gravitySpeed;
            dragPower *= DRAG;
            gravitySpeed = gravitySpeed * DRAG + GRAVITY;
        }
        return null;
    }


}
