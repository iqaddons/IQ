package net.iqaddons.mod.manager;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.iqaddons.mod.config.loader.PileConfigLoader;
import net.iqaddons.mod.model.spot.PileLocation;
import net.iqaddons.mod.model.spot.PreSpot;
import net.iqaddons.mod.model.spot.SupplyPosition;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.UnmodifiableView;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Slf4j
@Getter
public final class SupplyStateManager {

    private static final SupplyStateManager INSTANCE = new SupplyStateManager();

    private volatile List<SupplyPosition> activeSupplies = List.of();
    private volatile List<PileLocation> remainingPiles = List.of();

    private volatile PreSpot detectedPreSpot = null;
    private volatile boolean preSpotLocked = false;
    private volatile Instant suppliesPhaseStart = null;
    private volatile Long lastNoPreCheckAtMillis = null;
    private volatile int missingPre = 0;
    private volatile int suppliesCollected = 0;
    private volatile int currentSupplyProgress = 0;

    public void startSuppliesPhase() {
        if (suppliesPhaseStart != null) {
            return;
        }

        suppliesPhaseStart = Instant.now();
        log.debug("Supplies phase started");
    }

    public void updateSupplyPositions(@NotNull List<SupplyPosition> positions) {
        activeSupplies = List.copyOf(positions);
    }

    public void markNoPreCheckCompleted() {
        lastNoPreCheckAtMillis = System.currentTimeMillis();
        log.debug("No pre check completed at {}", lastNoPreCheckAtMillis);
    }

    @Contract(pure = true)
    public @Nullable Long getLastNoPreCheckAtMillis() {
        return lastNoPreCheckAtMillis;
    }

    @Contract(pure = true)
    public @NotNull @UnmodifiableView List<SupplyPosition> getActiveSupplies() {
        return activeSupplies;
    }

    public boolean tryDetectPreSpot(@NotNull Vec3 playerPos) {
        if (preSpotLocked) return false;

        PreSpot detected = PreSpot.fromPlayerPosition(playerPos);
        if (detected != null) {
            detectedPreSpot = detected;
            preSpotLocked = true;
            log.info("Pre spot detected: {}", detected.getDisplayName());
            return true;
        }

        return false;
    }

    private static final double PRE_CHECK_RADIUS = 18.0;

    public boolean hasPreSupply() {
        if (detectedPreSpot == null) return false;

        Vec3 preLoc = detectedPreSpot.getLocation();
        for (SupplyPosition supply : activeSupplies) {
            if (supply.isNear(preLoc, PRE_CHECK_RADIUS)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks whether the secondary spot (e.g. X Cannon) has its own supply.
     * <p>
     * The pre and secondary check circles overlap (X and X Cannon are only ~26 blocks apart), so a
     * pre supply that spawns on the side facing the secondary spot can sit inside both circles. One
     * crate can never be two supplies: a supply inside the pre circle only counts for the secondary
     * spot when another supply is left to cover the pre spot.
     */
    public @Nullable Boolean hasSecondarySupply() {
        if (detectedPreSpot == null || !detectedPreSpot.hasSecondaryLocation()) {
            return null;
        }

        Vec3 preLoc = detectedPreSpot.getLocation();
        Vec3 secondaryLoc = detectedPreSpot.getSecondaryLocation();
        double secondaryRadius = detectedPreSpot.getSecondaryCheckRadius();

        int preCandidates = 0;
        boolean secondaryCandidateInsidePre = false;
        for (SupplyPosition supply : activeSupplies) {
            boolean nearPre = supply.isNear(preLoc, PRE_CHECK_RADIUS);
            boolean nearSecondary = supply.isNear(secondaryLoc, secondaryRadius);
            if (nearPre) preCandidates++;
            if (!nearSecondary) continue;

            // Only near the secondary spot: it cannot be the pre supply.
            if (!nearPre) return true;
            secondaryCandidateInsidePre = true;
        }

        // A supply shared by both circles counts for the secondary spot only if another one covers the pre.
        return secondaryCandidateInsidePre && preCandidates >= 2;
    }

    public @Nullable SupplyPosition findSupplyNear(@NotNull Vec3 location, double radius) {
        for (SupplyPosition supply : activeSupplies) {
            if (supply.isNear(location, radius)) {
                return supply;
            }
        }
        return null;
    }

    public void markPileCompleted(@NotNull Vec3 armorStandPos) {
        List<PileLocation> updatedPiles = new ArrayList<>(remainingPiles);
        updatedPiles.removeIf(pile -> pile.isNearby(armorStandPos));
        remainingPiles = List.copyOf(updatedPiles);
    }

    public void setMissingPre(int value) {
        if (value != missingPre) {
            missingPre = value;
            log.debug("Missing pre set to: {}", value);
        }
    }

    public void setSupplyProgress(int value) {
        if (value != currentSupplyProgress) {
            currentSupplyProgress = value;
            log.debug("Current supply progress set to: {}", value);
        }
    }

    public void reloadPileLocations(@NotNull List<PileLocation> updatedPiles) {
        remainingPiles = List.copyOf(updatedPiles);
        log.debug("Pile locations reloaded: {} piles", updatedPiles.size());
    }

    public void resetRemainingPiles() {
        remainingPiles = List.copyOf(getDefaultPiles());
        log.debug("Remaining pile locations reset");
    }

    public void clearRemainingPiles() {
        remainingPiles = List.of();
        log.debug("Remaining pile locations cleared");
    }

    public void reset() {
        activeSupplies = List.of();
        remainingPiles = List.copyOf(getDefaultPiles());

        detectedPreSpot = null;
        preSpotLocked = false;
        suppliesPhaseStart = null;
        lastNoPreCheckAtMillis = null;

        missingPre = 0;
        suppliesCollected = 0;
        currentSupplyProgress = 0;
        log.debug("Supply state reset");
    }

    public long getElapsedTimeMillis() {
        if (suppliesPhaseStart == null) return 0;
        return System.currentTimeMillis() - Objects.requireNonNull(suppliesPhaseStart).toEpochMilli();
    }

    public long getElapsedTimeSeconds() {
        return getElapsedTimeMillis() / 1000;
    }

    @Contract(pure = true)
    public @NotNull String getTimeColor() {
        return switch (getTimeTier()) {
            case 0 -> "§f§l";
            case 1 -> "§5§l";
            case 2 -> "§9§l";
            case 3 -> "§a§l";
            case 4 -> "§2§l";
            case 5 -> "§e§l";
            default -> "§c§l";
        };
    }

    private int getTimeTier() {
        long time = getElapsedTimeMillis();
        if (time < 19000) return 0;
        if (time < 20000) return 1;
        if (time < 22600) return 2;
        if (time < 25000) return 3;
        if (time < 28000) return 4;
        if (time < 32000) return 5;
        return 6;
    }

    private @NotNull List<PileLocation> getDefaultPiles() {
        return PileConfigLoader.get().load();
    }

    public static SupplyStateManager get() {
        return INSTANCE;
    }
}
