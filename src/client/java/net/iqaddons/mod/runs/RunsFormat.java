package net.iqaddons.mod.runs;

import net.iqaddons.mod.config.categories.KuudraGeneralConfig;
import net.iqaddons.mod.features.widgets.CustomSplitsWidget;
import net.iqaddons.mod.features.widgets.FreshersTimerWidget;
import net.iqaddons.mod.model.kuudra.KuudraPhase;
import org.jetbrains.annotations.NotNull;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Color and date helpers shared by {@code /iq pb details}, the run hover and the leaderboard. */
public final class RunsFormat {
    private RunsFormat() {}

    /** Color lookups; injectable so plain-JVM tests do not need the config or HUD classes. */
    public interface Colors {
        String overall(double seconds);
        String phaseLabel(KuudraPhase phase);
        String phaseValue(double seconds, KuudraPhase phase);
        String supply(double seconds);
        String fresh(double seconds);
        /** Hypixel rank color of a player name ("§b"), or fallback when this client has not seen the player. */
        default String rank(String name, String fallback) { return fallback; }
    }

    /** The real in-game colors (config-backed). Only touch this from the game. */
    public static final class Live implements Colors {
        public static final Live INSTANCE = new Live();

        private Live() {}

        @Override public String overall(double seconds) { return CustomSplitsWidget.getOverallTimeColor(seconds); }
        @Override public String phaseLabel(@NotNull KuudraPhase phase) { return phaseSplitColor(phase); }
        @Override public String phaseValue(double seconds, @NotNull KuudraPhase phase) { return CustomSplitsWidget.getSplitColor(seconds, phase); }
        @Override public String supply(double seconds) { return supplyTimeColor(seconds); }
        @Override public String fresh(double seconds) { return FreshersTimerWidget.getTimeColor(seconds); }
        @Override public String rank(String name, String fallback) { return RankColors.get().color(name, fallback); }
    }

    public static @NotNull String supplyTimeColor(double seconds) {
        long millis = (long) (seconds * 1000.0);
        if (millis < 19000) return "§f§l";
        if (millis < 20000) return "§5§l";
        if (millis < 22600) return "§9§l";
        if (millis < 25000) return "§a§l";
        if (millis < 28000) return "§2§l";
        if (millis < 32000) return "§e§l";
        return "§c§l";
    }

    public static @NotNull String phaseSplitColor(@NotNull KuudraPhase phase) {
        return switch (phase) {
            case SUPPLIES -> KuudraGeneralConfig.SplitColorConfig.supplies.code();
            case BUILD    -> KuudraGeneralConfig.SplitColorConfig.build.code();
            case EATEN    -> KuudraGeneralConfig.SplitColorConfig.eaten.code();
            case STUN     -> KuudraGeneralConfig.SplitColorConfig.stun.code();
            case DPS      -> KuudraGeneralConfig.SplitColorConfig.dps.code();
            case SKIP     -> KuudraGeneralConfig.SplitColorConfig.skip.code();
            case BOSS     -> KuudraGeneralConfig.SplitColorConfig.boss.code();
            default       -> "§f";
        };
    }

    /** Same pattern as {@code IQCommand#formatPbDate}. */
    public static @NotNull String date(long epochMillis, @NotNull ZoneId zone) {
        if (epochMillis <= 0) return "--/--/----";
        return DateTimeFormatter.ofPattern("MM/dd/yyyy").format(Instant.ofEpochMilli(epochMillis).atZone(zone));
    }

    public static @NotNull String hourMinute(long epochMillis, @NotNull ZoneId zone) {
        if (epochMillis <= 0) return "--:--";
        return DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(epochMillis).atZone(zone));
    }

    public static @NotNull String secs(long ms) {
        return String.format(Locale.ROOT, "%.2f", ms / 1000.0);
    }

    public static @NotNull String statusColor(@NotNull String status) {
        return switch (status) {
            case "VERIFIED" -> "§a";
            case "UNVERIFIED" -> "§e";
            case "DISPUTED" -> "§6";
            case "REJECTED" -> "§c";
            default -> "§7";
        };
    }

    public static @NotNull String statusWord(@NotNull String status) {
        if (status.isEmpty()) return status;
        return status.charAt(0) + status.substring(1).toLowerCase(Locale.ROOT);
    }
}
