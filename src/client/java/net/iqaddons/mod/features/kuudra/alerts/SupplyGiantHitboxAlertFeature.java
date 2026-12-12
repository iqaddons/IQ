package net.iqaddons.mod.features.kuudra.alerts;

import net.iqaddons.mod.config.categories.PhaseOneConfig;
import net.iqaddons.mod.events.impl.WorldRenderEvent;
import net.iqaddons.mod.events.impl.ClientTickEvent;
import net.iqaddons.mod.events.impl.skyblock.supply.SupplyProgressEvent;
import net.iqaddons.mod.events.impl.skyblock.supply.SupplyPickupEvent;
import net.iqaddons.mod.events.impl.skyblock.supply.SupplyDropEvent;
import net.iqaddons.mod.mixin.accessor.HudAccessor;
import net.minecraft.network.chat.Component;
import net.iqaddons.mod.features.KuudraFeature;
import net.iqaddons.mod.model.kuudra.KuudraPhase;
import net.iqaddons.mod.utils.EntityDetectorUtil;
import net.iqaddons.mod.utils.MessageUtil;
import java.util.Comparator;
import net.minecraft.world.entity.InterpolationHandler;
import net.iqaddons.mod.utils.render.RenderColor;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Giant;
import net.minecraft.sounds.SoundSource;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class SupplyGiantHitboxAlertFeature extends KuudraFeature {

    private static final RenderColor PRIMARY_ALERT_COLOR = new RenderColor(255, 0, 0, 120);
    private static final RenderColor PRIMARY_ALERT_OUTLINE_COLOR = new RenderColor(255, 80, 80, 255);
    private static final RenderColor SECONDARY_ALERT_COLOR = new RenderColor(255, 255, 255, 70);
    private static final RenderColor SECONDARY_ALERT_OUTLINE_COLOR = new RenderColor(255, 255, 255, 230);
    private static final RenderColor NEARBY_COLOR = new RenderColor(255, 255, 255, 35);
    private static final RenderColor NEARBY_OUTLINE_COLOR = new RenderColor(255, 255, 255, 140);
    private static final String POSSIBLE_SUBTITLE = "§fPossible Double Pearl";
    private static final String NEED_SUBTITLE = "§cNeed Double Pearl";
    private static final int TITLE_FADE_IN_TICKS = 0;
    private static final int TITLE_STAY_TICKS = 2;
    private static final int TITLE_FADE_OUT_TICKS = 0;

    /*
     * Hypixel runs 1.8 server logic, so the double pearl decision must use the server's geometry,
     * not the modern client's:
     *  - 1.8 giant is 3.6 x 11.7 (zombie 0.6 x 1.95 scaled by 6); the modern client uses 3.6 x 12.0.
     *  - 1.8 eye height is 1.62 standing / 1.54 sneaking; the modern client crouch eye is 1.27.
     *  - EntityThrowable spawns at eye - 0.1, shifted 0.16 sideways by yaw, and hits any entity
     *    whose box expanded by 0.3 the pearl ray crosses, so starting inside it always hits the giant.
     */
    private static final double SERVER_GIANT_HALF_WIDTH = 1.8;
    private static final double SERVER_GIANT_HEIGHT = 11.7;
    private static final double SERVER_PLAYER_HALF_WIDTH = 0.3;
    private static final double SERVER_PLAYER_HEIGHT = 1.8;
    private static final double SERVER_STAND_EYE = 1.62;
    private static final double SERVER_SNEAK_EYE = 1.54;
    private static final double PEARL_SPAWN_BELOW_EYE = 0.10000000149011612;
    private static final double PEARL_SPAWN_SIDE = 0.1600000023841858;
    private static final double PEARL_HIT_MARGIN = 0.3;

    private boolean collectingSupply;
    private String activeSubtitle;
    private int highlightedGiantId = -1;
    private AlertLevel highlightedAlertLevel = AlertLevel.NONE;

    public SupplyGiantHitboxAlertFeature() {
        super(
                "supplyGiantHitboxAlert",
                "Supply Giant Hitbox Alert",
                () -> PhaseOneConfig.supplyGiantHitboxAlert,
                KuudraPhase.SUPPLIES
        );
    }

    @Override
    protected void onKuudraActivate() {
        subscribe(ClientTickEvent.class, this::onTick);
        subscribe(WorldRenderEvent.class, this::onRender);
        subscribe(SupplyProgressEvent.class, event -> {
            collectingSupply = event.getCurrentProgress() > 0 && event.getCurrentProgress() < 100;
            updateDetection();
        });
        subscribe(SupplyPickupEvent.class, event -> stopCollecting());
        subscribe(SupplyDropEvent.class, event -> {
            if (mc.player != null && event.playerName().equals(mc.player.getName().getString())) {
                stopCollecting();
            }
        });
    }

    @Override
    protected void onKuudraDeactivate() {
        stopCollecting();
        highlightedGiantId = -1;
        highlightedAlertLevel = AlertLevel.NONE;
    }

    private void onTick(@NotNull ClientTickEvent event) {
        if (!event.isInGame()) {
            collectingSupply = false;
        }
        updateDetection();
    }

    private void stopCollecting() {
        collectingSupply = false;
        clearSubtitle();
    }

    private void clearSubtitle() {
        if (activeSubtitle != null && mc.gui != null) {
            Component current = ((HudAccessor) mc.gui.hud).iq$getSubtitle();
            // Do not erase another feature's subtitle if it replaced ours.
            if (current != null && activeSubtitle.equals(current.getString())) {
                mc.gui.hud.setSubtitle(Component.empty());
            }
        }
        activeSubtitle = null;
    }

    private void updateDetection() {
        DetectionResult detectionResult = findMatchingCarrier();
        if (detectionResult == null) {
            highlightedGiantId = -1;
            highlightedAlertLevel = AlertLevel.NONE;
            clearSubtitle();
            return;
        }

        Giant giant = detectionResult.giant();
        AlertLevel currentLevel = detectionResult.alertLevel();
        if (collectingSupply && PhaseOneConfig.SupplyGiantHitboxConfig.supplyGiantHitboxTitle) {
            String subtitle = currentLevel == AlertLevel.PRIMARY ? NEED_SUBTITLE : POSSIBLE_SUBTITLE;
            if (currentLevel == AlertLevel.PRIMARY
                    && (!subtitle.equals(activeSubtitle) || highlightedGiantId != giant.getId())) {
                mc.level.playSound(mc.player, mc.player.blockPosition(), SoundEvents.VILLAGER_NO,
                        SoundSource.PLAYERS, 1.0f, 1.15f);
            }
            activeSubtitle = subtitle;
            // Refresh while collecting and overlapping; remove immediately on exit.
            MessageUtil.showTitle("", subtitle, TITLE_FADE_IN_TICKS, TITLE_STAY_TICKS, TITLE_FADE_OUT_TICKS);
        } else {
            clearSubtitle();
        }

        highlightedGiantId = giant.getId();
        highlightedAlertLevel = currentLevel;
    }
    private @Nullable DetectionResult findMatchingCarrier() {
        if (mc.player == null || mc.level == null) return null;

        Vec3 feet = mc.player.position();
        boolean sneaking = mc.player.isShiftKeyDown();
        return EntityDetectorUtil.getSupplyCarriers().stream()
                .map(giant -> new DetectionResult(giant, getAlertLevel(giant, feet, sneaking)))
                .filter(result -> result.alertLevel() != AlertLevel.NONE)
                .min(Comparator
                        .comparingInt((DetectionResult result) -> result.alertLevel().priority()).reversed()
                        .thenComparingDouble(result -> result.giant().distanceToSqr(mc.player)))
                .orElse(null);
    }

    /**
     * PRIMARY: the pearl spawns inside the giant's hit box for every yaw, so it always hits.
     * SECONDARY: it does for some yaw or sneak state, or the body touches the hit box.
     */
    private @NotNull AlertLevel getAlertLevel(@NotNull Giant giant, @NotNull Vec3 feet, boolean sneaking) {
        AABB hitBox = getPearlHitBox(giant);
        double currentSpawnY = feet.y + (sneaking ? SERVER_SNEAK_EYE : SERVER_STAND_EYE) - PEARL_SPAWN_BELOW_EYE;
        if (hitBox.inflate(-PEARL_SPAWN_SIDE, 0.0, -PEARL_SPAWN_SIDE).contains(feet.x, currentSpawnY, feet.z)) {
            return AlertLevel.PRIMARY;
        }

        AABB anyYawBox = hitBox.inflate(PEARL_SPAWN_SIDE, 0.0, PEARL_SPAWN_SIDE);
        if (anyYawBox.contains(feet.x, feet.y + SERVER_STAND_EYE - PEARL_SPAWN_BELOW_EYE, feet.z)
                || anyYawBox.contains(feet.x, feet.y + SERVER_SNEAK_EYE - PEARL_SPAWN_BELOW_EYE, feet.z)) {
            return AlertLevel.SECONDARY;
        }

        // Body (1.8 player box 0.6 x 1.8) touching the hit box, e.g. the giant top at the player's feet.
        AABB serverPlayerBox = new AABB(
                feet.x - SERVER_PLAYER_HALF_WIDTH, feet.y, feet.z - SERVER_PLAYER_HALF_WIDTH,
                feet.x + SERVER_PLAYER_HALF_WIDTH, feet.y + SERVER_PLAYER_HEIGHT, feet.z + SERVER_PLAYER_HALF_WIDTH
        );
        if (hitBox.intersects(serverPlayerBox)) {
            return AlertLevel.SECONDARY;
        }

        return AlertLevel.NONE;
    }

    /** Server-side 1.8 giant box, expanded by the pearl hit margin, at the giant's real position. */
    private @NotNull AABB getPearlHitBox(@NotNull Giant giant) {
        Vec3 pos = getServerPosition(giant);
        return new AABB(
                pos.x - SERVER_GIANT_HALF_WIDTH, pos.y, pos.z - SERVER_GIANT_HALF_WIDTH,
                pos.x + SERVER_GIANT_HALF_WIDTH, pos.y + SERVER_GIANT_HEIGHT, pos.z + SERVER_GIANT_HALF_WIDTH
        ).inflate(PEARL_HIT_MARGIN);
    }

    /**
     * While the client interpolates a move, {@code getX()} trails where the server already put the
     * giant. The interpolation target is the real position.
     */
    private static @NotNull Vec3 getServerPosition(@NotNull Giant giant) {
        InterpolationHandler interpolation = giant.getInterpolation();
        return interpolation != null && interpolation.hasActiveInterpolation()
                ? interpolation.position()
                : giant.position();
    }

    private void onRender(@NotNull WorldRenderEvent event) {
        if (PhaseOneConfig.SupplyGiantHitboxConfig.supplyGiantHitboxAlwaysNearby) {
            renderNearbyHitboxes(event);
        }
        if (mc.level == null || highlightedGiantId < 0) return;

        Entity entity = mc.level.getEntity(highlightedGiantId);
        if (!(entity instanceof Giant giant)) {
            highlightedGiantId = -1;
            highlightedAlertLevel = AlertLevel.NONE;
            return;
        }

        renderAlertHitbox(event, giant, highlightedAlertLevel);
    }

    /** Giants within the configured range that are not already highlighted by the alert. */
    private void renderNearbyHitboxes(@NotNull WorldRenderEvent event) {
        if (mc.player == null || mc.level == null) return;

        double range = PhaseOneConfig.SupplyGiantHitboxConfig.supplyGiantHitboxNearbyRange;
        double rangeSq = range * range;
        Vec3 feet = mc.player.position();
        for (Giant giant : EntityDetectorUtil.getSupplyCarriers()) {
            if (giant.getId() == highlightedGiantId && highlightedAlertLevel != AlertLevel.NONE) continue;

            AABB box = getPearlHitBox(giant);
            if (box.distanceToSqr(feet) > rangeSq) continue;

            renderStyledHitbox(event, box, NEARBY_COLOR, NEARBY_OUTLINE_COLOR);
        }
    }

    private void renderAlertHitbox(@NotNull WorldRenderEvent event, @NotNull Giant giant, @NotNull AlertLevel alertLevel) {
        if (alertLevel == AlertLevel.NONE) return;

        // Render the box the decision uses, snapped to the server position.
        AABB alertBox = getPearlHitBox(giant);
        RenderColor fillColor = alertLevel == AlertLevel.PRIMARY ? PRIMARY_ALERT_COLOR : SECONDARY_ALERT_COLOR;
        RenderColor outlineColor = alertLevel == AlertLevel.PRIMARY ? PRIMARY_ALERT_OUTLINE_COLOR : SECONDARY_ALERT_OUTLINE_COLOR;
        renderStyledHitbox(event, alertBox, fillColor, outlineColor);
    }

    private void renderStyledHitbox(
            @NotNull WorldRenderEvent event, @NotNull AABB alertBox,
            @NotNull RenderColor fillColor, @NotNull RenderColor outlineColor
    ) {
        switch (PhaseOneConfig.SupplyGiantHitboxConfig.supplyGiantHitboxStyle) {
            case SOLID -> event.drawFilled(alertBox, true, fillColor);
            case OUTLINE -> event.drawOutline(alertBox, true, outlineColor, 2.0f);
            case BOTH -> {
                event.drawFilled(alertBox, true, fillColor.withOpacity(fillColor.a * 0.55f));
                event.drawOutline(alertBox, true, outlineColor, 2.0f);
            }
        }
    }

    private enum AlertLevel {
        NONE(0),
        SECONDARY(1),
        PRIMARY(2);

        private final int priority;

        AlertLevel(int priority) {
            this.priority = priority;
        }

        private int priority() {
            return priority;
        }
    }

    private record DetectionResult(
            @NotNull Giant giant,
            @NotNull AlertLevel alertLevel
    ) {
    }
}
