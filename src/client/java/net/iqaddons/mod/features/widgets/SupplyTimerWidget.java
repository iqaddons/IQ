package net.iqaddons.mod.features.widgets;

import net.iqaddons.mod.model.kuudra.KuudraChatTriggers;
import lombok.extern.slf4j.Slf4j;
import net.iqaddons.mod.config.categories.PhaseOneConfig;
import net.iqaddons.mod.events.impl.ChatReceivedEvent;
import net.iqaddons.mod.events.impl.ClientTickEvent;
import net.iqaddons.mod.events.impl.skyblock.KuudraPhaseChangeEvent;
import net.iqaddons.mod.events.impl.skyblock.KuudraRunEndEvent;
import net.iqaddons.mod.events.impl.skyblock.SkyblockAreaChangeEvent;
import net.iqaddons.mod.events.impl.skyblock.supply.SupplyPlaceEvent;
import net.iqaddons.mod.hud.component.HudLine;
import net.iqaddons.mod.hud.element.HudAnchor;
import net.iqaddons.mod.hud.element.HudWidget;
import net.iqaddons.mod.manager.KuudraStateManager;
import net.iqaddons.mod.manager.SupplyStateManager;
import net.iqaddons.mod.model.kuudra.KuudraPhase;
import net.iqaddons.mod.features.kuudra.miscellaneous.SupplyPlacementEfficiencyFeature;
import net.iqaddons.mod.utils.ScoreboardUtils;
import net.iqaddons.mod.utils.StringUtils;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static net.iqaddons.mod.IQConstants.KUUDRA_AREA_ID;
import static net.iqaddons.mod.IQConstants.SKYBLOCK_AREA_ID;

@Slf4j
public class SupplyTimerWidget extends HudWidget {

    private static final long SUPPLY_SPAWN_COUNTDOWN_MS = 8850L;
    private static final long INSTANCE_EXIT_CONFIRMATION_MS = 1200L;
    private static final long PENDING_DELAY_TTL_MS = 5000L;
    private static final Pattern PLACEMENT_DELAY_PATTERN = Pattern.compile(
            "^Party > (?:\\[[^]]+] )?([A-Za-z0-9_]+): .*?Supply placed (\\d+(?:\\.\\d+)?)s",
            Pattern.CASE_INSENSITIVE
    );

    private final SupplyStateManager supplyState = SupplyStateManager.get();

    private final List<SupplyPickupEntry> pickupHistory = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, PendingDelay> pendingPlacementDelays = new ConcurrentHashMap<>();
    private volatile boolean persistUntilInstanceChange = false;
    private volatile boolean runWindowInitialized = false;
    private long supplySpawnCountdownEndMillis = -1L;
    private long pendingExitSinceMillis = -1L;

    public SupplyTimerWidget() {
        super(
                "supplyTimer",
                "Supply Timer",
                5.0f, 114.099754f,
                1.0f,
                HudAnchor.TOP_LEFT
        );

        setEnabledSupplier(() -> PhaseOneConfig.supplyTimers);
        setConfigTarget(PhaseOneConfig.class, "supplyTimers");
        setVisibilityCondition(() -> {
            var phase = KuudraStateManager.get().phase();
            boolean inTrackedPhases = KuudraPhase.isOneOf(
                    KuudraPhase.SUPPLIES, KuudraPhase.BUILD, KuudraPhase.EATEN,
                    KuudraPhase.STUN,  KuudraPhase.DPS, KuudraPhase.SKIP,
                    KuudraPhase.BOSS, KuudraPhase.COMPLETED
            ).test(phase);
            return inTrackedPhases || persistUntilInstanceChange;
        });

        setExampleLines(List.of(
                HudLine.of("§b§lSupply Times §8[§a4§8/§a6§8]"),
                HudLine.of("§bDarkJota §8(1/6) §f§l14.85s §8(§50.08s§8)"),
                HudLine.of("§aPeHenrii §8(2/6) §f§l15.23s §8(§90.21s§8)"),
                HudLine.of("§bckac10 §8(3/6) §f§l15.39s §8(§a0.44s§8)"),
                HudLine.of("§amennytb §8(4/6) §f§l16.04s §8(§f?§8)"),
                HudLine.of("§bDarkJota §8(5/6) §9§l21.55s §8(§e0.92s§8)"),
                HudLine.of("§bckac10 §8(6/6) §9§l22.48s §8(§c2.81s§8)")
        ));
    }

    @Override
    protected void onActivate() {
        if (KuudraStateManager.get().phase() == KuudraPhase.SUPPLIES) {
            beginNewRunWindow();
        }

        subscribe(SupplyPlaceEvent.class, this::onSupplyPlace);
        subscribe(KuudraPhaseChangeEvent.class, this::onPhaseChange);
        subscribe(SkyblockAreaChangeEvent.class, this::onAreaChange);
        subscribe(KuudraRunEndEvent.class, this::onRunEnd);
        subscribe(ChatReceivedEvent.class, this::onChatReceived);
        subscribe(ClientTickEvent.class, this::onTick);

        updateDisplay();
        log.info("Freshers Timer Widget has been activated");
    }

    @Override
    protected void onDeactivate() {
        persistUntilInstanceChange = false;
        resetLocalState();
        log.info("Freshers Timer Widget has been deactivated");
    }

    private void resetLocalState() {
        pickupHistory.clear();
        pendingPlacementDelays.clear();
        supplySpawnCountdownEndMillis = -1L;
        clearPendingExit();
    }

    private void beginNewRunWindow() {
        if (runWindowInitialized) {
            return;
        }

        runWindowInitialized = true;
        persistUntilInstanceChange = true;
        supplyState.startSuppliesPhase();
        resetLocalState();
        if (shouldRenderStaticCountdown()) {
            supplySpawnCountdownEndMillis = System.currentTimeMillis() + SUPPLY_SPAWN_COUNTDOWN_MS;
        }
    }

    private void onPhaseChange(@NotNull KuudraPhaseChangeEvent event) {
        if (event.isEnteringKuudra()) {
            resetOnInstanceChange();
        }

        if (event.currentPhase() == KuudraPhase.SUPPLIES) {
            beginNewRunWindow();
            updateDisplay();
        }
    }

    private void onRunEnd(@NotNull KuudraRunEndEvent event) {
        if (event.isUnexpectedlyEnded()) {
            armPendingExit();
        }
    }

    private void onAreaChange(@NotNull SkyblockAreaChangeEvent event) {
        if (!event.onSkyBlock()) {
            armPendingExit();
            return;
        }

        // Ignore transient blank area updates that occur when the scoreboard changes format
        // between phases (e.g. DPS -> SKIP). A blank newArea while still on SkyBlock does
        // not mean the player left the Kuudra instance.
        if (event.newArea().isBlank()) {
            return;
        }

        boolean stillInKuudraInstance = event.newArea().contains(KUUDRA_AREA_ID);
        if (stillInKuudraInstance) {
            clearPendingExit();
            return;
        }

        armPendingExit();
    }

    private void onTick(@NotNull ClientTickEvent event) {
        if (!event.isInGame()) {
            return;
        }

        confirmPendingExitIfNeeded();

        // Tick updates are countdown-only; instance resets should come from dedicated lifecycle events.

        if (pickupHistory.isEmpty() && hasActiveSupplySpawnCountdown()) {
            updateDisplay();
            return;
        }

        if (pickupHistory.isEmpty() && supplySpawnCountdownEndMillis > 0L) {
            supplySpawnCountdownEndMillis = -1L;
            updateDisplay();
        }
    }

    private void onChatReceived(@NotNull ChatReceivedEvent event) {
        String stripped = event.getStrippedMessage();
        if (isInstanceTransferMessage(stripped)) {
            resetOnInstanceChange();
            return;
        }

        Matcher matcher = PLACEMENT_DELAY_PATTERN.matcher(stripped);
        if (matcher.find()) {
            onPlacementDelay(matcher.group(1), Double.parseDouble(matcher.group(2)));
        }
    }

    // Tracked by the "Supply placed" text only, so other mods' messages (without [IQ]) also match.
    private void onPlacementDelay(@NotNull String playerName, double delaySeconds) {
        synchronized (pickupHistory) {
            for (int i = pickupHistory.size() - 1; i >= 0; i--) {
                SupplyPickupEntry entry = pickupHistory.get(i);
                if (entry.placementDelay() == null && isSamePlayer(entry.playerName(), playerName)) {
                    pickupHistory.set(i, entry.withPlacementDelay(delaySeconds));
                    updateDisplay();
                    return;
                }
            }
        }

        // Party message arrived before the supply placement message: keep it for the next entry.
        pendingPlacementDelays.put(playerName.toLowerCase(Locale.ROOT),
                new PendingDelay(delaySeconds, System.currentTimeMillis()));
    }

    private @Nullable Double consumePendingDelay(@NotNull String formattedPlayerName) {
        String key = StringUtils.stripFormatting(formattedPlayerName).strip().toLowerCase(Locale.ROOT);
        PendingDelay pending = pendingPlacementDelays.remove(key);
        if (pending == null || System.currentTimeMillis() - pending.receivedAt() > PENDING_DELAY_TTL_MS) {
            return null;
        }
        return pending.delaySeconds();
    }

    private static boolean isSamePlayer(@NotNull String formattedName, @NotNull String plainName) {
        return StringUtils.stripFormatting(formattedName).strip().equalsIgnoreCase(plainName);
    }

    private void resetOnInstanceChange() {
        runWindowInitialized = false;

        if (!persistUntilInstanceChange && pickupHistory.isEmpty()) {
            return;
        }

        persistUntilInstanceChange = false;
        resetLocalState();
        updateDisplay();
    }

    private void armPendingExit() {
        if (pendingExitSinceMillis < 0L) {
            pendingExitSinceMillis = System.currentTimeMillis();
        }
    }

    private void clearPendingExit() {
        pendingExitSinceMillis = -1L;
    }

    private void confirmPendingExitIfNeeded() {
        if (pendingExitSinceMillis < 0L) {
            return;
        }

        long now = System.currentTimeMillis();
        if (now - pendingExitSinceMillis < INSTANCE_EXIT_CONFIRMATION_MS) {
            return;
        }

        if (ScoreboardUtils.hasTitle(SKYBLOCK_AREA_ID) && ScoreboardUtils.isInArea(KUUDRA_AREA_ID)) {
            clearPendingExit();
            return;
        }

        clearPendingExit();
        resetOnInstanceChange();
    }

    private boolean isInstanceTransferMessage(@NotNull String message) {
        if (KuudraChatTriggers.isPlayerChat(message)) return false;
        return message.contains("Sending to server")
                || (message.contains("Starting in ") && message.contains(" seconds"));
    }

    private void onSupplyPlace(@NotNull SupplyPlaceEvent event) {
        if (supplySpawnCountdownEndMillis > 0L) {
            supplySpawnCountdownEndMillis = -1L;
        }

        String displayColor = resolveDisplayColorForPlacement();

        pickupHistory.add(new SupplyPickupEntry(
                event.playerName(),
                displayColor,
                event.currentSupply(),
                event.placedAt(),
                consumePendingDelay(event.playerName())
        ));

        updateDisplay();
    }

    private @NotNull String resolveDisplayColorForPlacement() {
        return supplyState.getTimeColor();
    }

    private void updateDisplay() {
        clearLines();

        int totalCollected = supplyState.getSuppliesCollected();
        if (totalCollected == 0 && !pickupHistory.isEmpty()) {
            totalCollected = pickupHistory.size();
        }

        addLine(HudLine.of(String.format(
                "%s§lSupply Times §8[%s%d§8/§a6§8]",
                PhaseOneConfig.SupplyTimesConfig.titleColor.code(),
                totalCollected >= 6 ? "§a" : "§e",
                totalCollected
        )));

        if (pickupHistory.isEmpty()) {
            if (hasActiveSupplySpawnCountdown()) {
                long remainingMs = Math.max(0L, supplySpawnCountdownEndMillis - System.currentTimeMillis());
                addLine(HudLine.of(String.format("§7Spawning in: %s%.2fs", getSupplySpawnCountdownColor(remainingMs), remainingMs / 1000.0)));
            } else {
                addLine(HudLine.of(PhaseOneConfig.SupplyTimesConfig.countdownWidget
                        ? "§7No placed supplies yet..."
                        : "§7No placed supplies yet..."));
            }
            markDimensionsDirty();
            return;
        }

        synchronized (pickupHistory) {
            for (SupplyPickupEntry entry : pickupHistory) {
                addLine(HudLine.of(String.format(
                        Locale.US,
                        "%s §8(%d/6) %s%.2fs%s",
                        entry.playerName(), entry.supplyNumber(),
                        entry.color(), entry.pickupAt(),
                        formatPlacementDelay(entry.placementDelay())
                )));
            }
        }

        markDimensionsDirty();
    }

    private boolean hasActiveSupplySpawnCountdown() {
        return shouldRenderStaticCountdown() && supplySpawnCountdownEndMillis > System.currentTimeMillis();
    }

    private boolean shouldRenderStaticCountdown() {
        return PhaseOneConfig.SupplyTimesConfig.countdown && !PhaseOneConfig.SupplyTimesConfig.countdownWidget;
    }

    private @NotNull String getSupplySpawnCountdownColor(long remainingMs) {
        double ratio = Math.min(1.0, Math.max(0.0, (double) remainingMs / SUPPLY_SPAWN_COUNTDOWN_MS));
        if (ratio > 0.75) {
            return "§a";
        }
        if (ratio > 0.50) {
            return "§e";
        }
        if (ratio > 0.25) {
            return "§6";
        }
        return "§c";
    }

    private @NotNull String formatPlacementDelay(@Nullable Double delaySeconds) {
        if (!PhaseOneConfig.SupplyTimesConfig.placementDelay) {
            return "";
        }
        if (delaySeconds == null) {
            return " §8(§f?§8)";
        }
        return String.format(Locale.US, " §8(%s%.2fs§8)",
                SupplyPlacementEfficiencyFeature.getEfficiencyColor(delaySeconds), delaySeconds);
    }

    private record SupplyPickupEntry(
            String playerName,
            String color,
            int supplyNumber,
            double pickupAt,
            @Nullable Double placementDelay
    ) {
        SupplyPickupEntry withPlacementDelay(double delaySeconds) {
            return new SupplyPickupEntry(playerName, color, supplyNumber, pickupAt, delaySeconds);
        }
    }

    private record PendingDelay(double delaySeconds, long receivedAt) {
    }
}
