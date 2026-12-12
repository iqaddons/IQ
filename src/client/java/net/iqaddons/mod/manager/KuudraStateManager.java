package net.iqaddons.mod.manager;

import lombok.extern.slf4j.Slf4j;
import net.iqaddons.mod.events.EventBus;
import net.iqaddons.mod.events.SubscriptionOwner;
import net.iqaddons.mod.events.impl.ChatReceivedEvent;
import net.iqaddons.mod.events.impl.ClientTickEvent;
import net.iqaddons.mod.events.impl.skyblock.KuudraPhaseChangeEvent;
import net.iqaddons.mod.events.impl.skyblock.KuudraRunEndEvent;
import net.iqaddons.mod.events.impl.skyblock.SkyblockAreaChangeEvent;
import net.iqaddons.mod.model.kuudra.KuudraBossInfo;
import net.iqaddons.mod.model.kuudra.KuudraContext;
import net.iqaddons.mod.model.kuudra.KuudraPhase;
import net.iqaddons.mod.model.kuudra.KuudraTier;
import net.iqaddons.mod.model.kuudra.KuudraChatTriggers;
import net.iqaddons.mod.model.kuudra.validator.KuudraStateValidator;
import net.iqaddons.mod.utils.KuudraLocationUtil;
import net.iqaddons.mod.utils.ScoreboardUtils;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static net.iqaddons.mod.IQConstants.*;

@Slf4j
public final class KuudraStateManager extends SubscriptionOwner {

    private static final Pattern KUUDRA_TIER_PATTERN = Pattern.compile("\\(T([1-5])\\)");
    private static final long INSTANCE_EXIT_CONFIRMATION_MS = 1200L;
    private static final String DEFEAT_MESSAGE = "DEFEAT";

    private static KuudraStateManager instance;

    private final AtomicReference<KuudraContext> contextRef = new AtomicReference<>(KuudraContext.empty());
    private final KuudraStateValidator validator = new KuudraStateValidator();
    private final KuudraDebugManager debugManager = KuudraDebugManager.get();
    private final Map<KuudraPhase, Duration> phaseDurations = new EnumMap<>(KuudraPhase.class);
    private long pendingExitSinceMillis = -1L;

    public void start() {
        subscribe(ClientTickEvent.class, this::onClientTick);
        EventBus.subscribe(ChatReceivedEvent.class, this::onChatReceived);
        EventBus.subscribe(SkyblockAreaChangeEvent.class, this::onSkyBlockAreaChange);

        instance = this;
    }

    private void onClientTick(@NotNull ClientTickEvent event) {
        confirmPendingExitIfNeeded();

        if (!context().isInRun()) return;

        var player = event.client().player;
        if (player == null) return;
        if (player.position().y() < 10
                && (context().phase() == KuudraPhase.SKIP
                || context().phase() == KuudraPhase.DPS)
        ) {
            setPhase(KuudraPhase.BOSS);
        }

        KuudraContext current = contextRef.get();
        if (current.phase().isInRun() && current.tier() == KuudraTier.UNKNOWN && event.isNthTick(10)) {
            detectTier().ifPresent(tier -> {
                KuudraContext updated = current.withTier(tier);
                if (contextRef.compareAndSet(current, updated)) {
                    log.info("Detected Kuudra tier during run: {}", tier.getDisplayName());
                }
            });
        }

        if (debugManager.isActive()) {
            return;
        }

        if (current.phase().isCombatPhase() || current.phase() == KuudraPhase.BOSS) {
            performBossScan(current);
        } else if (event.isNthTick(2)) {
            performBossScan(current);
        }

        if (!event.isNthTick(DEFAULT_CHECK_INTERVAL_TICKS)) return;
        if (current.phase() == KuudraPhase.NONE) return;

        KuudraStateValidator.ValidationResult result = validator.validate(current);
        if (result.isValid()) {
            KuudraContext validated = current.validated();
            contextRef.compareAndSet(current, validated);
            log.trace("Validation passed for phase {}", current.phase());
        } else {
            forceReset(KuudraRunEndEvent.EndReason.OTHER);
        }
    }

    private void onChatReceived(@NotNull ChatReceivedEvent event) {
        String message = event.getStrippedMessage();
        if (isInKuudra() && isInstanceTransferMessage(message)) {
            forceReset(KuudraRunEndEvent.EndReason.DISCONNECTED);
            return;
        }

        if (!isInSkyBlock()) return;

        if (isInKuudra() && isDefeatMessage(message) && isDefeatEligiblePhase(context().phase())) {
            forceReset(KuudraRunEndEvent.EndReason.DEFEATED);
            return;
        }

        KuudraPhase detected = KuudraPhase.fromMessage(message);
        if (detected == null) return;
        log.debug("Detected phase trigger in chat: {} -> {}", message.substring(0, Math.min(50, message.length())), detected);

        if (detected == KuudraPhase.NONE) {
            if (isInKuudra()) {
                forceReset(isInstanceTransferMessage(message)
                        ? KuudraRunEndEvent.EndReason.DISCONNECTED
                        : KuudraRunEndEvent.EndReason.OTHER);
            }

            return;
        }

        setPhase(detected);
    }

    private void onSkyBlockAreaChange(@NotNull SkyblockAreaChangeEvent event) {
        if (event.newArea().isBlank()) {
            log.debug("Ignoring blank area update while tracking Kuudra state");
            return;
        }

        if (!isInKuudra()) {
            clearPendingExit();
            return;
        }

        if (!event.onSkyBlock()) {
            armPendingExit();
            return;
        }

        if (event.newArea().contains(KUUDRA_AREA_ID)) {
            clearPendingExit();
            return;
        }

        armPendingExit();
    }

    public @NotNull KuudraPhase phase() {
        return contextRef.get().phase();
    }

    public @NotNull KuudraContext context() {
        return contextRef.get();
    }

    public boolean isInKuudra() {
        return contextRef.get().phase() != KuudraPhase.NONE;
    }

    private boolean isInSkyBlock() {
        return ScoreboardUtils.hasTitle(SKYBLOCK_AREA_ID);
    }

    public boolean isInRun() {
        return contextRef.get().isInRun();
    }

    public boolean setPhase(@NotNull KuudraPhase newPhase) {
        KuudraContext current = contextRef.get();
        if (current.phase() == newPhase) return false;
        if (current.phase() == KuudraPhase.NONE && newPhase != KuudraPhase.SUPPLIES) {
            log.warn("Ignoring phase transition while no run is active: {} -> {}", current.phase(), newPhase);
            return false;
        }

        if (newPhase == KuudraPhase.NONE) {
            return handleRunEnd(current, KuudraRunEndEvent.EndReason.OTHER);
        }

        if ((current.phase() == KuudraPhase.NONE || current.phase() == KuudraPhase.COMPLETED)
                && newPhase == KuudraPhase.SUPPLIES) {
            return handleRunStart();
        }

        KuudraLocationUtil.invalidateCache();
        return performPhaseTransition(current, newPhase);
    }

    public void forceReset(@NotNull KuudraRunEndEvent.EndReason reason) {
        KuudraContext current = contextRef.get();
        if (current.phase() == KuudraPhase.NONE) {
            return;
        }

        log.warn("Forcing state reset: {} (was in phase {})", reason, current.phase());
        handleRunEnd(current, reason);
    }

    public boolean beginDebugBossPhase(@NotNull net.minecraft.world.phys.Vec3 simulatedKuudraPosition) {
        KuudraContext current = contextRef.get();
        if (current.phase().isInRun() && !debugManager.isActive()) {
            log.warn("Ignoring Kuudra debug start while a real run is active");
            return false;
        }

        clearPendingExit();
        debugManager.start(simulatedKuudraPosition);
        phaseDurations.clear();

        KuudraContext debugContext = KuudraContext.entering(KuudraTier.UNKNOWN).withPhase(KuudraPhase.BOSS);
        KuudraContext previous = contextRef.getAndSet(debugContext);

        log.info("Started Kuudra debug boss phase at {}", simulatedKuudraPosition);
        EventBus.post(new KuudraPhaseChangeEvent(
                previous.phase(),
                KuudraPhase.BOSS,
                0
        ));
        return true;
    }

    public boolean endDebugBossPhase() {
        if (!debugManager.isActive()) {
            return false;
        }

        debugManager.stop();
        KuudraContext current = contextRef.get();
        if (current.phase() == KuudraPhase.NONE) {
            return true;
        }

        return handleRunEnd(current, KuudraRunEndEvent.EndReason.OTHER);
    }

    public @NotNull Optional<Duration> getPhaseDuration(@NotNull KuudraPhase phase) {
        return Optional.ofNullable(phaseDurations.get(phase));
    }

    public @NotNull Optional<Duration> currentPhaseDuration() {
        KuudraContext ctx = contextRef.get();
        if (ctx.phase() == KuudraPhase.NONE) {
            return Optional.empty();
        }

        return Optional.of(ctx.phaseDuration());
    }

    private boolean handleRunStart() {
        clearPendingExit();

        KuudraStateValidator.AreaInfo areaInfo = validator.detectAreaInfo();
        if (!areaInfo.canBeInRun()) {
            log.warn("Cannot start run - not in Kuudra area");
            return false;
        }

        KuudraLocationUtil.invalidateCache();

        KuudraTier tier = detectTier().orElse(KuudraTier.UNKNOWN);
        KuudraContext newContext = KuudraContext.entering(tier);
        KuudraContext old = contextRef.getAndSet(newContext);

        if (tier != KuudraTier.UNKNOWN) {
            log.info("Starting Kuudra run on tier {}", tier.getDisplayName());
        } else {
            log.debug("Starting Kuudra run with unknown tier (scoreboard tier not found)");
        }

        SupplyStateManager.get().reset();
        // Initialize supply timing baseline once per run; late feature activations must not shift it.
        SupplyStateManager.get().startSuppliesPhase();
        phaseDurations.clear();
        EventBus.post(new KuudraPhaseChangeEvent(
                old.phase(),
                KuudraPhase.SUPPLIES,
                0
        ));

        return true;
    }

    private boolean handleRunEnd(@NotNull KuudraContext current, @NotNull KuudraRunEndEvent.EndReason reason) {
        clearPendingExit();
        debugManager.stop();

        if (current.phase().isInRun()) {
            phaseDurations.put(current.phase(), current.phaseDuration());
        }

        KuudraPhase previousPhase = current.phase();
        long phaseDurationMs = current.phaseDuration().toMillis();
        KuudraTier runTier = current.tier();

        contextRef.set(KuudraContext.empty());
        KuudraLocationUtil.invalidateCache();
        SupplyStateManager.get().reset();

        Duration totalDuration = phaseDurations.values().stream()
                .reduce(Duration.ZERO, Duration::plus);

        log.info("Kuudra run ended: {} (total: {}ms)", reason, totalDuration.toMillis());
        EventBus.post(new KuudraPhaseChangeEvent(
                previousPhase,
                KuudraPhase.NONE,
                phaseDurationMs
        ));

        EventBus.post(new KuudraRunEndEvent(
                reason,
                runTier,
                totalDuration,
                Map.copyOf(phaseDurations)
        ));

        phaseDurations.clear();
        return true;
    }

    private boolean isInstanceTransferMessage(@NotNull String message) {
        return KuudraChatTriggers.isSystemLineContaining(message, "Sending to server")
                || KuudraChatTriggers.isSystemLineContaining(message, "Starting in 4 seconds...");
    }

    private boolean isDefeatMessage(@NotNull String message) {
        return DEFEAT_MESSAGE.equals(message.trim());
    }

    private boolean isDefeatEligiblePhase(@NotNull KuudraPhase phase) {
        return phase == KuudraPhase.BOSS || phase == KuudraPhase.COMPLETED;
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
        if (pendingExitSinceMillis < 0L || !isInKuudra()) {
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

        log.info("Confirmed leaving Kuudra instance after pending-exit window");
        forceReset(KuudraRunEndEvent.EndReason.DISCONNECTED);
    }

    private boolean performPhaseTransition(
            @NotNull KuudraContext current,
            @NotNull KuudraPhase newPhase
    ) {
        KuudraPhase previousPhase = current.phase();
        if (newPhase.getOrder() < previousPhase.getOrder()) {
            log.warn("Ignoring backward phase transition: {} -> {}", previousPhase, newPhase);
            return false;
        }

        if (previousPhase == KuudraPhase.DPS && newPhase == KuudraPhase.STUN) {
            log.warn("Invalid phase transition: {} -> {}", previousPhase, newPhase);
            return false;
        }

        Duration phaseDuration = current.phaseDuration();
        if (previousPhase.isInRun()) {
            phaseDurations.put(previousPhase, phaseDuration);
        }

        KuudraContext newContext = current.withPhase(newPhase);
        boolean updated = contextRef.compareAndSet(current, newContext);
        if (!updated) {
            log.warn("Concurrent modification during phase transition");
            return false;
        }

        log.info("Phase transition: {} -> {} ({}ms)",
                previousPhase.getDisplayName(),
                newPhase.getDisplayName(),
                phaseDuration.toMillis());

        EventBus.post(new KuudraPhaseChangeEvent(
                previousPhase,
                newPhase,
                phaseDuration.toMillis()
        ));

        if (newPhase == KuudraPhase.COMPLETED) {
            return handleRunEnd(current, KuudraRunEndEvent.EndReason.COMPLETED);
        }

        return true;
    }

    private void performBossScan(@NotNull KuudraContext current) {
        if (current.phase() == KuudraPhase.NONE) {
            if (current.bossInfo().isAlive()) {
                contextRef.compareAndSet(current, current.withBossInfo(KuudraBossInfo.empty()));
            }

            return;
        }

        var nextBossInfo = KuudraLocationUtil.findKuudra()
                .map(KuudraBossInfo::tracked)
                .orElseGet(KuudraBossInfo::empty);

        if (!current.bossInfo().equals(nextBossInfo)) {
            contextRef.compareAndSet(current, current.withBossInfo(nextBossInfo));
        }
    }

    private @NotNull Optional<KuudraTier> detectTier() {
        String area = ScoreboardUtils.getArea();
        Matcher matcher = KUUDRA_TIER_PATTERN.matcher(area);
        if (!matcher.find()) return Optional.empty();

        int tierLevel = Integer.parseInt(matcher.group(1));
        return KuudraTier.fromLevel(tierLevel);
    }

    public static KuudraStateManager get() {
        if (instance == null) {
            throw new IllegalStateException("KuudraStateManager not initialized yet");
        }

        return instance;
    }
}
