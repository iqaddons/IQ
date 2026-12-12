package net.iqaddons.mod.features.widgets;

import net.iqaddons.mod.model.kuudra.KuudraChatTriggers;
import lombok.extern.slf4j.Slf4j;
import net.iqaddons.mod.config.categories.KuudraGeneralConfig;
import net.iqaddons.mod.events.impl.ChatReceivedEvent;
import net.iqaddons.mod.events.impl.ClientTickEvent;
import net.iqaddons.mod.events.impl.skyblock.KuudraPhaseChangeEvent;
import net.iqaddons.mod.events.impl.skyblock.KuudraRunEndEvent;
import net.iqaddons.mod.events.impl.skyblock.SkyblockAreaChangeEvent;
import net.iqaddons.mod.hud.component.HudLine;
import net.iqaddons.mod.hud.element.HudAnchor;
import net.iqaddons.mod.hud.element.HudWidget;
import net.iqaddons.mod.manager.KuudraStateManager;
import net.iqaddons.mod.model.kuudra.KuudraPhase;
import net.iqaddons.mod.utils.ScoreboardUtils;
import net.iqaddons.mod.utils.TextColor;
import net.iqaddons.mod.utils.TimeUtils;
import org.jetbrains.annotations.NotNull;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static net.iqaddons.mod.IQConstants.KUUDRA_AREA_ID;
import static net.iqaddons.mod.IQConstants.SKYBLOCK_AREA_ID;

@Slf4j
public class CustomSplitsWidget extends HudWidget {

    private static final long INSTANCE_EXIT_CONFIRMATION_MS = 1200L;

    private static final Map<KuudraPhase, double[]> PHASE_THRESHOLDS = Map.of(
            KuudraPhase.SUPPLIES, new double[]{22.0, 23.0, 24.6, 27.0, 30.0, 34.0},
            KuudraPhase.BUILD, new double[]{12, 13.5, 15.0, 17.0, 19.0, 20.0},
            KuudraPhase.EATEN, new double[]{4.0, 4.4, 5.0, 5.5, 6.0, 7.0},
            KuudraPhase.STUN, new double[]{0.0, 0.0, 0.0, 0.1, 0.3, 0.8},
            KuudraPhase.DPS, new double[]{2.5, 3.2, 3.6, 3.8, 4.2, 4.5},
            KuudraPhase.SKIP, new double[]{3.5, 4.0, 4.6, 4.8, 5.0, 5.2},
            KuudraPhase.BOSS, new double[]{1.7, 2.0, 2.3, 2.8, 3.3, 4.0}
    );

    private static final double[] OVERALL_THRESHOLDS = {50.0, 52.49, 59.49, 65.0, 70.0, 80.0};

    private final KuudraStateManager stateManager = KuudraStateManager.get();
    private final Map<KuudraPhase, Double> splits = new EnumMap<>(KuudraPhase.class);
    private volatile boolean persistUntilInstanceChange = false;
    private long pendingExitSinceMillis = -1L;

    private final HudLine titleLine;
    private final HudLine suppliesLine;
    private final HudLine buildLine;
    private final HudLine eatenLine;
    private final HudLine stunLine;
    private final HudLine dpsLine;
    private final HudLine skipLine;
    private final HudLine bossLine;
    private final HudLine overallLine;
    private final HudLine paceLine;

    public CustomSplitsWidget() {
        super(
                "customSplits",
                "Custom Splits",
                5.0f, 4.851834f,
                1.0f,
                HudAnchor.TOP_LEFT
        );

        titleLine = HudLine.of(KuudraGeneralConfig.SplitColorConfig.title.code() + "§lKuudra Splits");
        suppliesLine = HudLine.of("§7Supplies §f0.00s");
        buildLine = HudLine.of("§7Build: §f0.00s");
        eatenLine = HudLine.of("§7Eaten: §f0.00s");
        stunLine = HudLine.of("§7Stun: §f0.00s");
        dpsLine = HudLine.of("§7DPS: §f0.00s");
        skipLine = HudLine.of("§7Skip: §f0.00s");
        bossLine = HudLine.of("§7Boss: §f0.00s");
        overallLine = HudLine.of("§7Overall: §f0.00s");
        paceLine = HudLine.of("§7Pace: §f0.00s");

        setEnabledSupplier(() -> KuudraGeneralConfig.customSplits);
        setConfigTarget(KuudraGeneralConfig.class, "customSplits");
        setVisibilityCondition(() -> {
            var phase = stateManager.phase();
            boolean inTrackedPhases = KuudraPhase.isOneOf(
                    KuudraPhase.SUPPLIES, KuudraPhase.BUILD, KuudraPhase.EATEN,
                    KuudraPhase.STUN, KuudraPhase.DPS, KuudraPhase.SKIP,
                    KuudraPhase.BOSS, KuudraPhase.COMPLETED
            ).test(phase);
            return inTrackedPhases || persistUntilInstanceChange;
        });

        setExampleLines(List.of(
                HudLine.of("§b§lKuudra Splits"),
                HudLine.of("§3Supplies: §f22.45s"),
                HudLine.of("§3Build: §914.32s"),
                HudLine.of("§3Eaten: §a5.21s"),
                HudLine.of("§3Stun: §f0.53s"),
                HudLine.of("§3DPS: §63.89s"),
                HudLine.of("§3Skip: §f0.00s"),
                HudLine.of("§3Boss: §c5.12s"),
                HudLine.of("§3Overall: §a51.00s"),
                HudLine.of("§3Pace: §953.50s")
        ));
    }

    @Override
    protected void onActivate() {
        if (stateManager.phase().isInRun() || stateManager.phase() == KuudraPhase.COMPLETED) {
            beginNewRunWindow();
        }

        resetSplits();
        loadExistingSplits();

        clearLines();
        addLines(
                titleLine, suppliesLine, buildLine,
                eatenLine, stunLine, dpsLine, skipLine,
                bossLine, overallLine, paceLine
        );

        subscribe(ClientTickEvent.class, this::onTick);
        subscribe(KuudraPhaseChangeEvent.class, this::onPhaseChange);
        subscribe(SkyblockAreaChangeEvent.class, this::onAreaChange);
        subscribe(KuudraRunEndEvent.class, this::onRunEnd);
        subscribe(ChatReceivedEvent.class, this::onChatReceived);

        updateDisplay();
    }

    @Override
    protected void onDeactivate() {
        persistUntilInstanceChange = false;
        clearPendingExit();
    }

    private void loadExistingSplits() {
        for (KuudraPhase phase : KuudraPhase.RUN_PHASES) {
            stateManager.getPhaseDuration(phase).ifPresent(duration -> {
                double seconds = duration.toMillis() / 1000.0;
                splits.put(phase, seconds);
            });
        }
    }

    private void resetSplits() {
        clearPendingExit();
        splits.clear();
        for (KuudraPhase phase : KuudraPhase.RUN_PHASES) {
            splits.put(phase, 0.0);
        }
    }

    private void onPhaseChange(@NotNull KuudraPhaseChangeEvent event) {
        if (event.isEnteringKuudra()) {
            beginNewRunWindow();
            resetSplits();
            updateDisplay();
            return;
        }

        if (event.currentPhase().isInRun() || event.currentPhase() == KuudraPhase.COMPLETED) {
            beginNewRunWindow();
        }

        KuudraPhase completedPhase = event.previousPhase();
        if (completedPhase.isActive() && event.phaseDurationMillis() > 0) {
            double seconds = event.phaseDurationMillis() / 1000.0;
            splits.put(completedPhase, seconds);
        }

        updateDisplay();
    }

    private void onAreaChange(@NotNull SkyblockAreaChangeEvent event) {
        if (!event.onSkyBlock()) {
            armPendingExit();
            return;
        }

        // Scoreboard format transitions can produce transient blank area updates.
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

    private void onRunEnd(@NotNull KuudraRunEndEvent event) {
        if (event.isUnexpectedlyEnded()) {
            armPendingExit();
        }
    }

    private void onChatReceived(@NotNull ChatReceivedEvent event) {
        if (isInstanceTransferMessage(event.getStrippedMessage())) {
            resetOnInstanceChange();
        }
    }

    private void onTick(@NotNull ClientTickEvent event) {
        if (!event.isInGame()) return;

        confirmPendingExitIfNeeded();

        KuudraPhase currentPhase = stateManager.phase();
        if (currentPhase == KuudraPhase.NONE || currentPhase == KuudraPhase.COMPLETED) {
            return;
        }

        stateManager.currentPhaseDuration().ifPresent(duration -> {
            double seconds = duration.toMillis() / 1000.0;
            splits.put(currentPhase, seconds);
        });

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

    private void beginNewRunWindow() {
        persistUntilInstanceChange = true;
        clearPendingExit();
    }

    private void resetOnInstanceChange() {
        clearPendingExit();

        boolean hasNonZeroSplit = splits.values().stream().anyMatch(value -> value > 0.0);
        if (!persistUntilInstanceChange && !hasNonZeroSplit) {
            return;
        }

        persistUntilInstanceChange = false;
        resetSplits();
        updateDisplay();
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

    private void updateDisplay() {
        titleLine.text(KuudraGeneralConfig.SplitColorConfig.title.code() + "§lKuudra Splits");

        updatePhaseLine(suppliesLine, "Supplies", KuudraPhase.SUPPLIES);
        updatePhaseLine(buildLine, "Build", KuudraPhase.BUILD);
        updatePhaseLine(eatenLine, "Eaten", KuudraPhase.EATEN);
        updatePhaseLine(stunLine, "Stun", KuudraPhase.STUN);
        updatePhaseLine(dpsLine, "DPS", KuudraPhase.DPS);
        updatePhaseLine(skipLine, "Skip", KuudraPhase.SKIP);
        updatePhaseLine(bossLine, "Boss", KuudraPhase.BOSS);

        double overall = calculateOverall();
        overallLine.text(String.format("%sOverall: %s%s",
                KuudraGeneralConfig.SplitColorConfig.overall.code(),
                getOverallTimeColor(overall),
                TimeUtils.formatTime(overall))
        );

        double pace = calculatePace();
        paceLine.text(String.format("%sPace: %s%s",
                KuudraGeneralConfig.SplitColorConfig.pace.code(),
                getOverallTimeColor(pace),
                TimeUtils.formatTime(pace))
        );

        markDimensionsDirty();
    }

    private void updatePhaseLine(@NotNull HudLine line, @NotNull String label, @NotNull KuudraPhase phase) {
        double time = splits.getOrDefault(phase, 0.0);

        line.text(String.format("%s%s: %s%s",
                getPhaseColor(label), label,
                getSplitColor(time, phase),
                TimeUtils.formatTime(time))
        );
    }

    private double calculateOverall() {
        return splits.values().stream()
                .mapToDouble(Double::doubleValue)
                .sum();
    }

    private double calculatePace() {
        Map<KuudraPhase, Double> paceBenchmarks = Map.of(
                KuudraPhase.SUPPLIES, KuudraGeneralConfig.CustomSplitsBenchmarks.supplies,
                KuudraPhase.BUILD, KuudraGeneralConfig.CustomSplitsBenchmarks.build,
                KuudraPhase.EATEN, KuudraGeneralConfig.CustomSplitsBenchmarks.eaten,
                KuudraPhase.STUN, KuudraGeneralConfig.CustomSplitsBenchmarks.stun,
                KuudraPhase.SKIP, KuudraGeneralConfig.CustomSplitsBenchmarks.skip,
                KuudraPhase.DPS, KuudraGeneralConfig.CustomSplitsBenchmarks.dps,
                KuudraPhase.BOSS, KuudraGeneralConfig.CustomSplitsBenchmarks.boss
        );

        double pace = 0.0;
        for (KuudraPhase phase : KuudraPhase.RUN_PHASES) {
            double currentTime = splits.getOrDefault(phase, 0.0);
            double benchmark = paceBenchmarks.getOrDefault(phase, 0.0);

            pace += Math.max(currentTime, benchmark);
        }

        return pace;
    }

    public static @NotNull String getSplitColor(double time, @NotNull KuudraPhase phase) {
        double[] thresholds = PHASE_THRESHOLDS.get(phase);
        if (thresholds == null) return "§f";

        return getSplitColor(time, thresholds);
    }

    private static @NotNull String getSplitColor(double time, double @NotNull [] thresholds) {
        if (time <= 0) return "§f";

        if (time <= thresholds[0]) return TextColor.WHITE.code();
        if (time <= thresholds[1]) return TextColor.DARK_PURPLE.code();
        if (time <= thresholds[2]) return TextColor.BLUE.code();
        if (time <= thresholds[3]) return TextColor.GREEN.code();
        if (time <= thresholds[4]) return TextColor.GOLD.code();
        if (time <= thresholds[5]) return TextColor.RED.code();
        return TextColor.DARK_RED.code();
    }

    private String getPhaseColor(@NotNull String label) {
        return switch (label) {
            case "Supplies" -> KuudraGeneralConfig.SplitColorConfig.supplies.code();
            case "Build" -> KuudraGeneralConfig.SplitColorConfig.build.code();
            case "Eaten" -> KuudraGeneralConfig.SplitColorConfig.eaten.code();
            case "Stun" -> KuudraGeneralConfig.SplitColorConfig.stun.code();
            case "DPS" -> KuudraGeneralConfig.SplitColorConfig.dps.code();
            case "Skip" -> KuudraGeneralConfig.SplitColorConfig.skip.code();
            case "Boss" -> KuudraGeneralConfig.SplitColorConfig.boss.code();
            default -> "§8";
        };
    }

    public static @NotNull String getOverallTimeColor(double time) {
        if (time <= 0) return "§f";
        if (time >= 52.5 && time <= 59.0) return "§9";
        if (time >= 50.0 && time <= 52.49) return "§5";
        return getSplitColor(time, OVERALL_THRESHOLDS);
    }
}
