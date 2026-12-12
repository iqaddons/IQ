package net.iqaddons.mod.integration.rpc;

/**
 * What one Discord Rich Presence text slot shows. Constant names are PascalCase on purpose: the config
 * screen turns {@code PowerRank} into "Power Rank", and saved configs store the constant name.
 */
public enum RpcLine {
    Off("Show nothing on this line"),
    Tier("Kuudra tier, like Infernal Kuudra"),
    Phase("Current phase, like Phase: Boss"),
    TierAndPhase("Tier and phase on one line"),
    PowerRank("Your Power Ranking place and points"),
    PowerPoints("Your Power Ranking points"),
    PB("Your fastest IQ verified run"),
    Completions("Infernal runs counted by IQ"),
    Wins("Times you placed first in a Daily, Weekly or Monthly"),
    TopTen("Times you placed in a top 10"),
    SessionRuns("Runs finished since the presence started"),
    Party("Party size out of 4");

    private final String description;

    RpcLine(String description) {
        this.description = description;
    }

    /** Read by the config screen to explain each option. */
    public String description() {
        return description;
    }
}
