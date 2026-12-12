package net.iqaddons.mod.utils.pearl;

import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Predicts where a thrown pearl puts the player on Hypixel (1.8 server rules).
 *
 * <p>1.8 moves a throwable by its full velocity, then applies drag and gravity. When the move of a tick would hit a
 * block, the thrower is teleported to the pearl position at the start of that tick (not to the hit point) and then
 * falls straight down. Starting from the spawn packet state keeps the prediction on the server's own numbers instead
 * of the client's interpolated copy of the pearl.</p>
 */
public final class PearlServerLanding {

    private static final double DRAG = 0.9900000095367432;
    private static final double GRAVITY = 0.029999999329447746;
    /** 1.8 spawn packets floor positions to 1/32 of a block. */
    private static final double POSITION_UNIT = 1.0 / 32.0;
    private static final double PLAYER_HALF_WIDTH = 0.3;
    private static final double GROUND_SEARCH_DEPTH = 24.0;

    /** Returns the first block hit on the segment, or null when the segment is clear. */
    @FunctionalInterface
    public interface Collider {
        @Nullable Vec3 hit(@NotNull Vec3 from, @NotNull Vec3 to);
    }

    /**
     * @param pearlPosition where the pearl is (start of a server tick)
     * @param teleport      player feet right after the teleport (pearl position before impact)
     * @param impact        point the pearl hit
     * @param ticks         ticks simulated until impact
     */
    public record Landing(@NotNull Vec3 pearlPosition, @NotNull Vec3 teleport, @NotNull Vec3 impact, int ticks) {
    }

    private PearlServerLanding() {
    }

    public static @Nullable Landing predict(@NotNull Level level, @NotNull Vec3 start, @NotNull Vec3 velocity, int maxTicks) {
        return predict(worldCollider(level), start, velocity, maxTicks);
    }

    public static @Nullable Landing predict(@NotNull Collider collider, @NotNull Vec3 start, @NotNull Vec3 velocity,
                                            int maxTicks) {
        if (velocity.lengthSqr() < 1.0E-10) return null;
        Vec3 position = start;
        Vec3 motion = velocity;
        for (int tick = 1; tick <= maxTicks; tick++) {
            Vec3 next = position.add(motion);
            Vec3 impact = collider.hit(position, next);
            if (impact != null) {
                return new Landing(position, position, impact, tick);
            }
            position = next;
            motion = new Vec3(motion.x * DRAG, motion.y * DRAG - GRAVITY, motion.z * DRAG);
        }
        return null;
    }

    /**
     * Hypixel places the player at the horizontal centre of the block that holds the pearl's pre-impact position
     * (in-game diagnostics: every landing was x.5/z.5, and that block matched the pre-impact one in 11 of 13 clean
     * throws versus 6 of 13 for the impact block).
     */
    public static @NotNull Vec3 hypixelTeleport(@NotNull Vec3 preImpact) {
        return new Vec3(Math.floor(preImpact.x) + 0.5, preImpact.y, Math.floor(preImpact.z) + 0.5);
    }

    /** Feet position once the teleported player has fallen onto the highest block under their hitbox. */
    public static @NotNull Vec3 standingPosition(@NotNull Collider collider, @NotNull Vec3 teleport) {
        double ground = Double.NEGATIVE_INFINITY;
        double[][] offsets = {
                {0, 0},
                {PLAYER_HALF_WIDTH, PLAYER_HALF_WIDTH}, {PLAYER_HALF_WIDTH, -PLAYER_HALF_WIDTH},
                {-PLAYER_HALF_WIDTH, PLAYER_HALF_WIDTH}, {-PLAYER_HALF_WIDTH, -PLAYER_HALF_WIDTH}
        };
        for (double[] offset : offsets) {
            Vec3 top = teleport.add(offset[0], 0.0, offset[1]);
            Vec3 hit = collider.hit(top, top.add(0.0, -GROUND_SEARCH_DEPTH, 0.0));
            if (hit != null) ground = Math.max(ground, hit.y);
        }
        return Double.isInfinite(ground) ? teleport : new Vec3(teleport.x, ground, teleport.z);
    }

    /**
     * Undo the floor() bias of a 1.8 spawn position: when every axis sits on the 1/32 grid, the real value was
     * anywhere in the next 1/32, so its centre is the unbiased estimate.
     */
    public static @NotNull Vec3 unbiasSpawnPosition(@NotNull Vec3 position) {
        if (!onGrid(position.x) || !onGrid(position.y) || !onGrid(position.z)) return position;
        double half = POSITION_UNIT / 2.0;
        return position.add(half, half, half);
    }

    private static boolean onGrid(double value) {
        double scaled = value / POSITION_UNIT;
        return Math.abs(scaled - Math.rint(scaled)) < 1.0E-6;
    }

    public static @NotNull Collider worldCollider(@NotNull Level level) {
        return (from, to) -> {
            BlockHitResult hit = level.clip(new ClipContext(
                    from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
            return hit.getType() == HitResult.Type.BLOCK ? hit.getLocation() : null;
        };
    }
}
