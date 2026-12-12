package net.iqaddons.mod.runs;

import net.iqaddons.mod.config.categories.KuudraGeneralConfig;
import net.iqaddons.mod.config.categories.KuudraGeneralConfig.KuudraWrLeaderboardConfig;

/**
 * The "Kuudra Leaderboard" feature switches. The main toggle gates every part of it:
 * when it is off nothing is submitted, alerted or shown.
 */
public final class WrSettings {
    private WrSettings() {}

    public static boolean enabled() {
        return KuudraGeneralConfig.kuudraWrLeaderboard;
    }

    public static boolean trackRuns() {
        return enabled() && KuudraWrLeaderboardConfig.trackRuns;
    }

    public static boolean possibleWrMessage() {
        return trackRuns() && KuudraWrLeaderboardConfig.possibleWrMessage;
    }

    /** The chat line when the Daily, Weekly or Monthly period resets. */
    public static boolean resetAlert() {
        return enabled() && KuudraWrLeaderboardConfig.resetAlert;
    }

    /** The chat line with the winners when the Daily, Weekly or Monthly ends. */
    public static boolean resultsAlert() {
        return enabled() && KuudraWrLeaderboardConfig.resultsAlert;
    }

    /** The record icon before the names of current record holders in chat. */
    public static boolean recordIcons() {
        return enabled() && KuudraWrLeaderboardConfig.showRecordIcons;
    }

    public static boolean completions() {
        return enabled() && KuudraWrLeaderboardConfig.completions;
    }

    public static boolean powerRanking() {
        return enabled() && KuudraWrLeaderboardConfig.powerRanking;
    }

    public static boolean playerStats() {
        return enabled() && KuudraWrLeaderboardConfig.playerStats;
    }

    /** The joining player's profile in chat, with a [Kick] button. */
    public static boolean profileOnPartyJoin() {
        return enabled() && KuudraWrLeaderboardConfig.profileOnPartyJoin;
    }

    /** /iq lb shows only the best run of each party instead of every run. */
    public static boolean bestRunPerParty() {
        return KuudraWrLeaderboardConfig.bestRunPerParty;
    }

    /** The record alert chat line for this category. */
    public static boolean recordAlert(RecordAnnounce.Category category) {
        return enabled() && KuudraWrLeaderboardConfig.recordAlert && category(category);
    }

    /** The sound that goes with a record alert that is shown. */
    public static boolean soundAlert(RecordAnnounce.Category category) {
        return recordAlert(category) && KuudraWrLeaderboardConfig.soundAlert;
    }

    static boolean category(RecordAnnounce.Category category) {
        return switch (category) {
            case DAILY -> KuudraWrLeaderboardConfig.alertDaily;
            case WEEKLY -> KuudraWrLeaderboardConfig.alertWeekly;
            case MONTHLY -> KuudraWrLeaderboardConfig.alertMonthly;
            case LIFETIME -> KuudraWrLeaderboardConfig.alertLifetime;
        };
    }
}
