package net.iqaddons.mod.features.kuudra.tracker;

import lombok.extern.slf4j.Slf4j;
import net.iqaddons.mod.model.kuudra.ArchfiendHelmetMessage;
import net.iqaddons.mod.utils.ChestProfitUtil;
import net.iqaddons.mod.utils.kuudra.KuudraDropNames;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;

/**
 * Pairs the High Class Archfiend Helmet chat result ("JACKPOT! You just DOUBLED a ..." /
 * "WOMP WOMP! You just DELETED a ...") with the Kuudra chest the player just opened.
 *
 * <p>A chat line alone is never trusted: it only counts when it is a whole system line (no
 * player name or chat prefix in front), a Kuudra chest of this player was opened within
 * {@link #MATCH_WINDOW_MILLIS}, the named item is in that chest and that chest has no result
 * yet. The value comes from the chest item and the price data, never from the message.
 *
 * <p>Auto Croesus opens the free and the paid chest of a run back to back, so the roll line of
 * one chest can arrive after the next chest was opened, or before its own chest event. Recent
 * chests and lines are both kept for the window, and a line is matched to the newest chest that
 * holds its item, instead of only to the last chest.
 */
@Slf4j
final class ArchfiendHelmetTracker {

    private static final long MATCH_WINDOW_MILLIS = 8_000L;
    private static final int MAX_KEPT = 4;

    /** One helmet roll, valued in coins. {@code value} is always positive. */
    record Result(boolean doubled, @NotNull String itemName, long value) {
    }

    private record OpenedChest(@NotNull List<ItemStack> items, long openedAt) {
    }

    private record PendingMessage(boolean doubled, @NotNull String itemName, int quantity, long receivedAt) {
    }

    /** Newest first. A chest leaves the list once a roll was matched to it (one roll per chest). */
    private final Deque<OpenedChest> recentChests = new ArrayDeque<>();
    /** Oldest first. */
    private final Deque<PendingMessage> pendingMessages = new ArrayDeque<>();

    /** A Kuudra chest of this player was opened. Returns a result when a message was waiting for it. */
    synchronized @Nullable Result onChestOpened(@NotNull List<Slot> slots) {
        List<ItemStack> items = new ArrayList<>();
        for (ItemStack stack : ChestProfitUtil.getChestItems(slots)) {
            items.add(stack.copy());
        }
        recentChests.addFirst(new OpenedChest(items, System.currentTimeMillis()));
        while (recentChests.size() > MAX_KEPT) recentChests.removeLast();
        return tryMatch();
    }

    /** Returns a result when the line is a helmet roll for a chest that was just opened. */
    synchronized @Nullable Result onChat(@NotNull String strippedMessage) {
        ArchfiendHelmetMessage message = ArchfiendHelmetMessage.parse(strippedMessage);
        if (message == null) return null;

        pendingMessages.addLast(new PendingMessage(message.doubled(), message.itemName(), message.quantity(), System.currentTimeMillis()));
        while (pendingMessages.size() > MAX_KEPT) pendingMessages.removeFirst();
        return tryMatch();
    }

    synchronized void reset() {
        recentChests.clear();
        pendingMessages.clear();
    }

    /** Matches at most one waiting line; a line with no chest yet keeps waiting until the window ends. */
    private @Nullable Result tryMatch() {
        long now = System.currentTimeMillis();
        pendingMessages.removeIf(message -> {
            if (now - message.receivedAt() <= MATCH_WINDOW_MILLIS) return false;
            // Kept in latest.log so a roll that was not counted can be looked into.
            log.info("Archfiend Helmet roll not counted: no opened Kuudra chest with '{}' within {} ms (open chests: {})",
                    message.itemName(), MATCH_WINDOW_MILLIS, describeChests());
            return true;
        });
        recentChests.removeIf(chest -> now - chest.openedAt() > MATCH_WINDOW_MILLIS);

        for (Iterator<PendingMessage> messages = pendingMessages.iterator(); messages.hasNext(); ) {
            PendingMessage message = messages.next();
            String normalizedName = KuudraDropNames.normalize(message.itemName());

            for (Iterator<OpenedChest> chests = recentChests.iterator(); chests.hasNext(); ) {
                OpenedChest chest = chests.next();
                if (Math.abs(message.receivedAt() - chest.openedAt()) > MATCH_WINDOW_MILLIS) continue;

                ItemStack match = findItem(chest, normalizedName);
                if (match == null) continue;

                // One roll per chest: both sides are used up.
                messages.remove();
                chests.remove();
                return toResult(message, match);
            }
        }
        return null;
    }

    private @NotNull String describeChests() {
        List<String> chests = new ArrayList<>();
        for (OpenedChest chest : recentChests) {
            List<String> names = new ArrayList<>();
            for (ItemStack stack : chest.items()) names.add(KuudraDropNames.normalize(stack.getHoverName().getString()));
            chests.add(names.toString());
        }
        return chests.isEmpty() ? "none" : String.join(" ", chests);
    }

    private static @Nullable ItemStack findItem(@NotNull OpenedChest chest, @NotNull String normalizedName) {
        for (ItemStack stack : chest.items()) {
            if (KuudraDropNames.candidateNames(stack).contains(normalizedName)) {
                return stack;
            }
        }
        return null;
    }

    private static @NotNull Result toResult(@NotNull PendingMessage message, @NotNull ItemStack match) {
        double stackValue = ChestProfitUtil.calculateItemValue(match);
        int stackQuantity = Math.max(1, ChestProfitUtil.resolveItemQuantity(match));
        double value = message.quantity() > 0
                ? stackValue / stackQuantity * Math.min(message.quantity(), stackQuantity)
                : stackValue;

        return new Result(message.doubled(), message.itemName(), Math.max(0L, Math.round(value)));
    }
}
