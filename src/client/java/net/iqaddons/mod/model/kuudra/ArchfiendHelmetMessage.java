package net.iqaddons.mod.model.kuudra;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A High Class Archfiend Helmet result line, e.g. "JACKPOT! You just DOUBLED a Burning Kuudra Core!"
 * or "WOMP WOMP! You just DELETED a Enchanted Book (Inferno I)!".
 *
 * @param itemName name as written in chat, with any " xN" kept
 * @param quantity the " xN" amount, or 0 when the line has none
 */
public record ArchfiendHelmetMessage(boolean doubled, @NotNull String itemName, int quantity) {

    private static final Pattern RESULT_PATTERN = Pattern.compile(
            "^(JACKPOT!|WOMP WOMP!) You just (DOUBLED|DELETED) an? (.+?)!$"
    );
    private static final Pattern QUANTITY_SUFFIX = Pattern.compile("\\s+x([\\d,]+)$", Pattern.CASE_INSENSITIVE);

    /**
     * Parses a stripped chat line. Only a whole system line counts: anything with a player name,
     * a channel prefix or text around it returns null, so typed copies are never read.
     */
    public static @Nullable ArchfiendHelmetMessage parse(@NotNull String strippedMessage) {
        String message = strippedMessage.trim();
        if (KuudraChatTriggers.isPlayerChat(message)) return null;

        Matcher matcher = RESULT_PATTERN.matcher(message);
        if (!matcher.matches()) return null;

        boolean doubled = matcher.group(2).equals("DOUBLED");
        // Hypixel always pairs JACKPOT with DOUBLED and WOMP WOMP with DELETED.
        if (doubled != matcher.group(1).equals("JACKPOT!")) return null;

        String itemName = matcher.group(3).trim();
        if (itemName.isEmpty()) return null;

        int quantity = 0;
        Matcher quantityMatcher = QUANTITY_SUFFIX.matcher(itemName);
        if (quantityMatcher.find()) {
            try {
                quantity = Integer.parseInt(quantityMatcher.group(1).replace(",", ""));
            } catch (NumberFormatException ignored) {
                quantity = 0;
            }
        }
        return new ArchfiendHelmetMessage(doubled, itemName, quantity);
    }
}
