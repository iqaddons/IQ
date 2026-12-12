package net.iqaddons.mod.features.kuudra.waypoints;

import net.minecraft.util.Mth;

import lombok.extern.slf4j.Slf4j;
import net.iqaddons.mod.config.categories.PhaseOneConfig;
import net.iqaddons.mod.events.impl.ArmorStandRenderEvent;
import net.iqaddons.mod.events.impl.ClientTickEvent;
import net.iqaddons.mod.events.impl.WorldRenderEvent;
import net.iqaddons.mod.features.KuudraFeature;
import net.iqaddons.mod.manager.SupplyStateManager;
import net.iqaddons.mod.model.kuudra.KuudraPhase;
import net.iqaddons.mod.model.spot.SupplyPosition;
import net.iqaddons.mod.utils.EntityDetectorUtil;
import net.iqaddons.mod.utils.StringUtils;
import net.iqaddons.mod.utils.render.RenderColor;
import net.iqaddons.mod.utils.render.WorldRenderUtils;
import net.minecraft.client.renderer.entity.state.ArmorStandRenderState;
import net.minecraft.world.entity.monster.Giant;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.HashSet;
import java.util.Set;

@Slf4j
public class SupplyWaypointsFeature extends KuudraFeature {

    private static final int UPDATE_INTERVAL_TICKS = 2;
    private static final int BEACON_HEIGHT = 100;
    private static final float SUPPLY_PULL_CIRCLE_RADIUS = (float) SupplyPosition.PULL_CIRCLE_RADIUS;
    private static final int SUPPLY_PULL_CIRCLE_SEGMENTS = 60;
    private static final float SUPPLY_PULL_CIRCLE_THICKNESS = 0.08f;

    private static final double HITBOX_JOIN_RADIUS_SQ = 3.0 * 3.0;
    private static final double HITBOX_LEAVE_RADIUS_SQ = 5.0 * 5.0;
    private static final double HITBOX_MAX_VERTICAL_GAP = 4.0;

    private final SupplyStateManager supplyState = SupplyStateManager.get();
    private final Set<Integer> supplyZombies = new HashSet<>();

    public SupplyWaypointsFeature() {
        super(
                "supplyWaypoints",
                "Supply Waypoints",
                () -> PhaseOneConfig.supplyWaypoints,
                KuudraPhase.SUPPLIES
        );
    }

    @Override
    protected void onKuudraActivate() {
        subscribe(ClientTickEvent.class, this::onTick);
        subscribe(WorldRenderEvent.class, this::onRender);
        subscribe(ArmorStandRenderEvent.class, this::onArmorStandRender);
    }

    /**
     * Hides the vanilla supply nametags. Matched by name only: while a supply is pulled the
     * computed waypoint swings with the giant's yaw, so a distance check let the tags flicker back.
     */
    private void onArmorStandRender(@NotNull ArmorStandRenderEvent event) {
        if (!PhaseOneConfig.SupplyWaypointsConfig.hideSupplyNametags) return;

        ArmorStandRenderState state = event.getRenderState();
        if (state == null || state.nameTag == null) return;

        String name = StringUtils.stripFormatting(state.nameTag.getString()).trim().toUpperCase(Locale.ROOT);
        if (isSupplyNametag(name)) {
            event.setCancelled(true);
        }
    }

    private static boolean isSupplyNametag(@NotNull String name) {
        return name.contains("CLICK TO PICK UP")
                || name.contains("HOOK CLOSER")
                || name.equals("SUPPLIES");
    }

    @Override
    protected void onKuudraDeactivate() {
        supplyZombies.clear();
    }

    private void onTick(@NotNull ClientTickEvent event) {
        if (!event.isInGame()) return;
        if (!event.isNthTick(UPDATE_INTERVAL_TICKS)) return;

        // Carriers use the pre-26.2 linear interpolation (SupplyCarrierInterpolationMixin), so
        // sampling getX()/getYRot() every 2 ticks reproduces the old waypoint behavior exactly.
        List<SupplyPosition> positions = new ArrayList<>();
        for (Giant giant : EntityDetectorUtil.getSupplyCarriers()) {
            positions.add(SupplyPosition.fromGiant(
                        giant.getX(),
                        giant.getZ(),
                        giant.getYRot(),
                        giant.getId()
            ));
        }

        supplyState.updateSupplyPositions(positions);
    }

    private void onRender(@NotNull WorldRenderEvent event) {
        List<SupplyPosition> supplies = supplyState.getActiveSupplies();
        if (supplies.isEmpty() || mc.level == null) return;

        List<Zombie> zombies = PhaseOneConfig.SupplyWaypointsConfig.supplyHitBox
                ? EntityDetectorUtil.getEntitiesOfType(Zombie.class)
                : List.of();

        double halfBox = PhaseOneConfig.SupplyWaypointsConfig.supplyWaypointBoxSize / 2.0;
        RenderColor waypointColor = RenderColor.fromArgb(PhaseOneConfig.SupplyWaypointsConfig.supplyWaypointColor);
        RenderColor pullCircleColor = RenderColor.fromArgb(PhaseOneConfig.SupplyWaypointsConfig.supplyPullCircleColor);
        RenderColor pullCircleActiveColor = RenderColor.fromArgb(PhaseOneConfig.SupplyWaypointsConfig.supplyPullCircleActiveColor);
        RenderColor interactionBoxColor = RenderColor.fromArgb(PhaseOneConfig.SupplyWaypointsConfig.supplyInteractionBoxColor);
        RenderColor interactionBoxInRangeColor = RenderColor.fromArgb(PhaseOneConfig.SupplyWaypointsConfig.supplyInteractionBoxInRangeColor);

        float partialTick = event.tickCounter().getGameTimeDeltaPartialTick(false);
        if (PhaseOneConfig.SupplyWaypointsConfig.supplyHitBox) {
            renderSupplyHitboxes(event, supplies, zombies, partialTick, interactionBoxColor, interactionBoxInRangeColor);
        } else {
            supplyZombies.clear();
        }

        for (SupplyPosition supply : supplies) {
            // Rendered as sampled on tick (no per-frame lerp), like before 26.2.
            AABB renderBox = new AABB(
                    supply.position().x + 0.5 - halfBox,
                    supply.position().y - 1,
                    supply.position().z + 1.5 - halfBox,
                    supply.position().x + 0.5 + halfBox,
                    supply.position().y,
                    supply.position().z + 1.5 + halfBox);
            event.drawStyledWithBeam(renderBox, BEACON_HEIGHT, true, waypointColor, renderStyle());

            if (PhaseOneConfig.SupplyWaypointsConfig.supplyPullCircle) {
                renderSupplyPullCircle(
                        event,
                        supply.getPullCircleCenter(),
                        PhaseOneConfig.SupplyWaypointsConfig.supplyPullCircleBobberRange && isBobberInsideSupplyPullRange(supply)
                                ? pullCircleActiveColor
                                : pullCircleColor
                );
            }
        }
    }

    /**
     * Draws the interaction zombies of each supply.
     * <p>
     * The waypoint position is sampled every {@link #UPDATE_INTERVAL_TICKS} ticks while the zombies
     * move every frame, so during a pull a fixed radius made the outer zombies pop in and out
     * (flicker). Distances are taken from the crate center, and a zombie that joined a supply
     * stays until it is clearly away from every crate (hysteresis).
     */
    private void renderSupplyHitboxes(
            @NotNull WorldRenderEvent event,
            @NotNull List<SupplyPosition> supplies,
            @NotNull List<Zombie> zombies,
            float partialTick,
            @NotNull RenderColor normalColor,
            @NotNull RenderColor inRangeColor
    ) {
        Set<Integer> present = new HashSet<>();
        for (Zombie zombie : zombies) {
            if (zombie.isRemoved()) continue;

            AABB box = zombie.getBoundingBox().move(Mth.lerp(partialTick, zombie.xo, zombie.getX()) - zombie.getX(), Mth.lerp(partialTick, zombie.yo, zombie.getY()) - zombie.getY(), Mth.lerp(partialTick, zombie.zo, zombie.getZ()) - zombie.getZ());
            double distanceSq = nearestCrateDistanceSq(supplies, box.getBottomCenter());
            boolean tracked = supplyZombies.contains(zombie.getId());
            if (distanceSq >= (tracked ? HITBOX_LEAVE_RADIUS_SQ : HITBOX_JOIN_RADIUS_SQ)) continue;

            present.add(zombie.getId());
            renderInteractionHitbox(event, box, normalColor, inRangeColor);
        }

        supplyZombies.clear();
        supplyZombies.addAll(present);
    }

    /** Squared distance to the closest crate center; vertical gaps beyond the crate height count as far. */
    private static double nearestCrateDistanceSq(@NotNull List<SupplyPosition> supplies, @NotNull Vec3 point) {
        double best = Double.MAX_VALUE;
        for (SupplyPosition supply : supplies) {
            Vec3 center = supply.getPullCircleCenter();
            if (Math.abs(point.y - center.y) > HITBOX_MAX_VERTICAL_GAP) continue;

            double dx = point.x - center.x;
            double dz = point.z - center.z;
            best = Math.min(best, dx * dx + dz * dz);
        }
        return best;
    }

    private void renderSupplyPullCircle(
            @NotNull WorldRenderEvent event,
            @NotNull Vec3 center,
            @NotNull RenderColor color
    ) {
        event.drawThickCircleOutline(center, SUPPLY_PULL_CIRCLE_RADIUS, SUPPLY_PULL_CIRCLE_THICKNESS,
                SUPPLY_PULL_CIRCLE_SEGMENTS, false, color);
    }

    private void renderInteractionHitbox(
            @NotNull WorldRenderEvent event,
            @NotNull AABB box,
            @NotNull RenderColor normalColor,
            @NotNull RenderColor inRangeColor
    ) {
        if (!PhaseOneConfig.SupplyWaypointsConfig.supplyInteractionBoxRange || mc.player == null) {
            event.drawStyledBox(box, true, normalColor, renderStyle());
            return;
        }

        AABB inRange = getInteractionRangeSection(box, mc.player.getEyePosition(), mc.player.entityInteractionRange());
        if (inRange == null) {
            event.drawStyledBox(box, true, normalColor, renderStyle());
            return;
        }

        // Split instead of overlaying boxes, so faces are never rendered twice.
        if (box.minY < inRange.minY) {
            event.drawStyledBox(new AABB(box.minX, box.minY, box.minZ, box.maxX, inRange.minY, box.maxZ),
                    true, normalColor, renderStyle());
        }
        event.drawStyledBox(inRange, true, inRangeColor, renderStyle());
        if (inRange.maxY < box.maxY) {
            event.drawStyledBox(new AABB(box.minX, inRange.maxY, box.minZ, box.maxX, box.maxY, box.maxZ),
                    true, normalColor, renderStyle());
        }
    }

    /** Exact vertical interval whose closest point is inside vanilla's eye-based entity reach sphere. */
    private @Nullable AABB getInteractionRangeSection(
            @NotNull AABB box,
            @NotNull Vec3 eyePosition,
            double interactionRange
    ) {
        double dx = axisDistance(eyePosition.x, box.minX, box.maxX);
        double dz = axisDistance(eyePosition.z, box.minZ, box.maxZ);
        double verticalRangeSq = interactionRange * interactionRange - dx * dx - dz * dz;
        if (verticalRangeSq <= 0.0) return null;

        double verticalRange = Math.sqrt(verticalRangeSq);
        double minY = Math.max(box.minY, eyePosition.y - verticalRange);
        double maxY = Math.min(box.maxY, eyePosition.y + verticalRange);
        if (minY >= maxY) return null;

        return new AABB(box.minX, minY, box.minZ, box.maxX, maxY, box.maxZ);
    }

    private double axisDistance(double point, double min, double max) {
        if (point < min) return min - point;
        if (point > max) return point - max;
        return 0.0;
    }

    private static WorldRenderUtils.RenderStyle renderStyle() {
        return PhaseOneConfig.SupplyWaypointsConfig.supplyWaypointRenderStyle.toRenderStyle();
    }

    private boolean isBobberInsideSupplyPullRange(@NotNull SupplyPosition supply) {
        if (mc.player == null) return false;
        return mc.player.fishing != null && supply.isInsidePullCircle(mc.player.fishing.position());
    }
}
