package net.iqaddons.mod.gametest;

import net.iqaddons.mod.model.kuudra.KuudraChatTriggers;

/**
 * Chat spoof guard used by the supply, fresh and chest detectors: anything a player types must never count as a
 * Hypixel system line, or anyone could fake supply times on the leaderboard by pasting them in party chat.
 */
public final class KuudraChatTriggersTest {

    private static final String PICKUP = "You retrieved some of Elle's supplies from the Lava!";
    private static final String FRESH = "Your Fresh Tools Perk bonus doubles your building speed for the next 10 seconds!";

    public static void main(String[] args) {
        // Spoofs: player chat in every channel.
        spoof("Party > [MVP++] Sasukeyy: DarkJota recovered a supply in 13.88s (1/6)");
        spoof("Party > Sasukeyy: DarkJota recovered one of Elle's supplies! (1/6)");
        spoof("[MVP+] Sasukeyy: DarkJota recovered one of Elle's supplies! (1/6)");
        spoof("Guild > [VIP] Sasukeyy [Member]: DarkJota recovered one of Elle's supplies! (2/6)");
        spoof("Co-op > Sasukeyy: " + PICKUP);
        spoof("From [MVP+] Sasukeyy: " + PICKUP);
        spoof("Party > Sasukeyy: " + FRESH);
        spoof("[123] [MVP+] Sasukeyy: Sasukeyy dropped Elle's supplies back into the lava! Oops!");

        // Real system lines.
        real("[MVP+] DarkJota recovered one of Elle's supplies! (1/6)");
        real("DarkJota recovered one of Elle's supplies! (6/6)");
        real(PICKUP);
        real(FRESH);
        real("[MVP++] Sasukeyy dropped Elle's supplies back into the lava! Oops!");

        check(KuudraChatTriggers.isSystemLineContaining(FRESH, FRESH), "real fresh line accepted");
        check(!KuudraChatTriggers.isSystemLineContaining("Party > X: " + FRESH, FRESH), "party fresh copy rejected");
        check(KuudraChatTriggers.isElleLine("[NPC] Elle: Not again!", "Not again!"), "Elle NPC line accepted");
        check(!KuudraChatTriggers.isElleLine("Party > X: [NPC] Elle: Not again!", "Not again!"), "Elle copy rejected");

        System.out.println("KuudraChatTriggersTest passed");
    }

    private static void spoof(String line) {
        check(KuudraChatTriggers.isPlayerChat(line), "player chat not detected: " + line);
    }

    private static void real(String line) {
        check(!KuudraChatTriggers.isPlayerChat(line), "system line flagged as chat: " + line);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
