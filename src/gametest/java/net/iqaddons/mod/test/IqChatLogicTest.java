package net.iqaddons.mod.gametest;

import net.iqaddons.mod.chat.ChatText;
import net.iqaddons.mod.chat.ReconnectBackoff;

/** Plain JVM checks for IQ Chat text rules, command argument parsing and reconnect delays. */
public final class IqChatLogicTest {
    public static void main(String[] args) {
        check(ChatText.sanitize("\u00a7a\u00a7lHi \u00a7rthere\u00a7").equals("Hi there"), "formatting codes stripped");
        check(ChatText.sanitize("  a\n\tb\u0000c\u202e d ").equals("a b c d"), "control characters and spaces");
        check(ChatText.sanitize(null).isEmpty(), "null is empty");

        check(ChatText.isDuration("10m") && ChatText.isDuration("1d12h") && ChatText.isDuration("perm"), "durations accepted");
        check(!ChatText.isDuration("10") && !ChatText.isDuration("spam") && !ChatText.isDuration("m10"), "non-durations refused");

        var both = ChatText.splitDurationAndReason("7d  spamming links ");
        check("7d".equals(both.duration()) && "spamming links".equals(both.reason()), "duration + reason " + both);
        var reasonOnly = ChatText.splitDurationAndReason("being rude");
        check(reasonOnly.duration() == null && "being rude".equals(reasonOnly.reason()), "reason only " + reasonOnly);
        var durationOnly = ChatText.splitDurationAndReason("perm");
        check("perm".equals(durationOnly.duration()) && durationOnly.reason() == null, "duration only " + durationOnly);

        check(ChatText.mentions("hey darkjota, gg", "DarkJota"), "mention found case-insensitively");
        check(!ChatText.mentions("darkjotas", "DarkJota") && !ChatText.mentions("xdarkjota", "DarkJota"), "partial words are not mentions");

        // Must match mojangServerId() in vps/iq-chat/src/hub.ts.
        check(ChatText.mojangServerId("abc").equals("e939745acb44edff13992ee4f74103e7a33d37f4"), "derived serverId matches the server");

        ReconnectBackoff low = new ReconnectBackoff(() -> 0.0);
        check(low.next() == 1_500 && low.next() == 3_000 && low.next() == 6_000, "doubles from 2 s with -25% jitter");
        for (int i = 0; i < 20; i++) low.next();
        check(low.next() == 225_000, "capped at 5 min minus jitter");
        ReconnectBackoff high = new ReconnectBackoff(() -> 1.0);
        for (int i = 0; i < 30; i++) check(high.next() <= 375_000, "never above cap plus jitter");
        high.reset();
        check(high.next() == 2_500, "reset starts over");
        check(new ReconnectBackoff(() -> 0.5).atLeast(300_000) == 300_000, "minimum applies");

        System.out.println("IqChatLogicTest passed");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
