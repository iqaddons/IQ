package net.iqaddons.mod.utils.pearl;

import lombok.extern.slf4j.Slf4j;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;

/**
 * Logs ground truth for the player's own pearls: throw state, the server spawn packet and the position the server
 * teleports the player to. Lines start with "Pearl Diagnostics" so they can be compared with the predictions.
 * Logged at DEBUG only, so release builds stay quiet unless the logger is turned up.
 */
@Slf4j
public final class PearlLandingDiagnostics {

    private static final double OWN_PEARL_MAX_DISTANCE = 3.0;
    private static final long TELEPORT_WINDOW_MS = 6_000L;

    private static Vec3 throwFeet;
    private static Vec3 spawn;
    private static Vec3 movement;
    private static float yaw;
    private static float pitch;
    private static boolean sneaking;
    private static long throwMs = -1L;
    private static int throwId;

    private PearlLandingDiagnostics() {
    }

    public static void onPearlSpawn(int entityId, @NotNull Vec3 position, @NotNull Vec3 velocity) {
        if (!log.isDebugEnabled()) return;
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return;
        Vec3 eye = player.position().add(0.0, player.getEyeHeight(), 0.0);
        if (position.distanceTo(eye) > OWN_PEARL_MAX_DISTANCE) return;

        throwFeet = player.position();
        spawn = position;
        movement = velocity;
        yaw = player.getYRot();
        pitch = player.getXRot();
        sneaking = player.isShiftKeyDown();
        throwMs = System.currentTimeMillis();
        throwId = entityId;

        Vec3 offset = spawn.subtract(throwFeet);
        double yawRad = Math.toRadians(yaw);
        double side = offset.x * Math.cos(yawRad) + offset.z * Math.sin(yawRad);
        log.debug(String.format(Locale.ROOT,
                "Pearl Diagnostics: throw id=%d feet=(%.5f, %.5f, %.5f) yaw=%.4f pitch=%.4f sneak=%s spawn=(%.5f, %.5f, %.5f) "
                        + "spawnMinusFeet=(%.5f, %.5f, %.5f) side=%.4f motion=(%.6f, %.6f, %.6f) speed=%.5f",
                entityId, throwFeet.x, throwFeet.y, throwFeet.z, yaw, pitch, sneaking, spawn.x, spawn.y, spawn.z,
                offset.x, offset.y, offset.z, side, movement.x, movement.y, movement.z, movement.length()));
    }

    public static void onPlayerTeleport() {
        if (!log.isDebugEnabled()) return;
        Minecraft mc = Minecraft.getInstance();
        if (throwMs < 0L || mc.player == null || mc.level == null) return;
        if (System.currentTimeMillis() - throwMs > TELEPORT_WINDOW_MS) {
            throwMs = -1L;
            return;
        }
        throwMs = -1L;

        Vec3 actual = mc.player.position();
        PearlServerLanding.Landing predicted = PearlServerLanding.predict(mc.level, spawn, movement, 200);
        if (predicted == null) {
            log.debug(String.format(Locale.ROOT, "Pearl Diagnostics: landed id=%d actual=(%.5f, %.5f, %.5f) predicted=none",
                    throwId, actual.x, actual.y, actual.z));
            return;
        }
        Vec3 pre = predicted.teleport();
        Vec3 hit = predicted.impact();
        Vec3 snapped = PearlServerLanding.hypixelTeleport(pre);
        log.debug(String.format(Locale.ROOT,
                "Pearl Diagnostics: landed id=%d actual=(%.5f, %.5f, %.5f) preImpact=(%.5f, %.5f, %.5f) impact=(%.5f, %.5f, %.5f) "
                        + "errPreXZ=%.4f errImpactXZ=%.4f errSnappedXZ=%.4f ticks=%d",
                throwId, actual.x, actual.y, actual.z, pre.x, pre.y, pre.z, hit.x, hit.y, hit.z,
                Math.hypot(actual.x - pre.x, actual.z - pre.z), Math.hypot(actual.x - hit.x, actual.z - hit.z),
                Math.hypot(actual.x - snapped.x, actual.z - snapped.z), predicted.ticks()));
    }
}
