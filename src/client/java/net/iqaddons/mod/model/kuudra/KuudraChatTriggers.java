package net.iqaddons.mod.model.kuudra;

import org.jetbrains.annotations.NotNull;

/**
 * Helpers to tell real Hypixel system/NPC messages apart from text typed by players.
 * <p>
 * Every player message (all chat, party, guild, co-op, DMs) is rendered as {@code <prefix> Name: text},
 * while the Kuudra triggers are either NPC lines ({@code [NPC] Elle: ...}) or plain system lines without
 * a {@code ": "} separator. Rejecting player chat prevents anyone from spoofing run state by pasting the
 * trigger text in chat.
 */
public final class KuudraChatTriggers {

    private static final String NPC_PREFIX = "[NPC] ";
    private static final String ELLE_PREFIX = NPC_PREFIX + "Elle: ";
    private static final String CHAT_SEPARATOR = ": ";

    private KuudraChatTriggers() {
    }

    /**
     * @return true when the stripped message looks like something a player typed (has a {@code "Name: "}
     * separator and is not an NPC dialogue line).
     */
    public static boolean isPlayerChat(@NotNull String message) {
        String trimmed = message.trim();
        return trimmed.indexOf(CHAT_SEPARATOR) > 0 && !trimmed.startsWith(NPC_PREFIX);
    }

    /**
     * @return true only for a genuine Elle NPC line starting with the given dialogue text.
     */
    public static boolean isElleLine(@NotNull String message, @NotNull String dialogue) {
        return message.trim().startsWith(ELLE_PREFIX + dialogue);
    }

    /**
     * @return true for a system line (not player chat) containing the given text.
     */
    public static boolean isSystemLineContaining(@NotNull String message, @NotNull String text) {
        return message.contains(text) && !isPlayerChat(message);
    }

    /**
     * @return true for a system line (not player chat) ending with the given text.
     */
    public static boolean isSystemLineEndingWith(@NotNull String message, @NotNull String suffix) {
        return message.trim().endsWith(suffix) && !isPlayerChat(message);
    }
}
