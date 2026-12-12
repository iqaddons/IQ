package net.iqaddons.mod.features.kuudra.tracker;

import lombok.RequiredArgsConstructor;
import net.iqaddons.mod.manager.ChestCounterManager;
import net.iqaddons.mod.utils.MessageUtil;
import net.iqaddons.mod.utils.kuudra.CroesusMenu;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.AbstractContainerMenu;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Corrects the Chest Tracker from what the Croesus / Vesuvius pages actually show.
 * <p>
 * Each page title carries {@code (page/total)}. A page is counted once its contents stay
 * the same for a few ticks, and the tracker is only rewritten when every page of the menu
 * was counted in the same session and the total differs from the stored value, so reopening
 * the menu never repeats the chat message.
 */
@RequiredArgsConstructor
final class CroesusChestSync {

    private static final int STABLE_TICKS = 3;
    private static final long SESSION_TTL_TICKS = 20L * 60L * 2L;

    private final ChestCounterManager manager;

    private final Map<Integer, Integer> pageCounts = new HashMap<>();
    private final AtomicBoolean invalidated = new AtomicBoolean(false);
    private int totalPages = 0;
    private long lastCommitTick = 0L;

    private int observedContainerId = -1;
    private int observedPage = -1;
    private int observedCount = -1;
    private int stableTicks = 0;
    private boolean observedCommitted = false;
    /** Menu that received a click; its slots may be client-predicted, so it is not counted anymore. */
    private @Nullable Screen clickedScreen = null;

    void onTick(@Nullable Screen screen, long tickCount) {
        if (invalidated.getAndSet(false)
                || (totalPages > 0 && tickCount - lastCommitTick > SESSION_TTL_TICKS)) {
            clearSession();
        }

        if (screen != clickedScreen) {
            clickedScreen = null;
        }

        if (clickedScreen != null || !(screen instanceof AbstractContainerScreen<?> containerScreen)) {
            resetObservation();
            return;
        }

        Optional<CroesusMenu.Page> page = CroesusMenu.parsePage(containerScreen.getTitle().getString());
        if (page.isEmpty()) {
            resetObservation();
            return;
        }

        AbstractContainerMenu menu = containerScreen.getMenu();
        if (!CroesusMenu.isLoaded(menu)) {
            return;
        }

        int count = CroesusMenu.countRunsWithChests(menu);
        if (menu.containerId != observedContainerId || page.get().page() != observedPage || count != observedCount) {
            observedContainerId = menu.containerId;
            observedPage = page.get().page();
            observedCount = count;
            stableTicks = 0;
            observedCommitted = false;
            return;
        }

        if (observedCommitted || ++stableTicks < STABLE_TICKS) {
            return;
        }

        observedCommitted = true;
        commitPage(page.get(), count, tickCount);
    }

    /**
     * The client predicts a click before the server answers: the clicked run leaves its slot and
     * the page would be counted one short. Must be called before the click is applied.
     */
    void onClick(@NotNull Screen screen) {
        clickedScreen = screen;
    }

    /** Chests were opened or a run ended: page counts seen so far are no longer valid. */
    void invalidate() {
        invalidated.set(true);
    }

    private void commitPage(@NotNull CroesusMenu.Page page, int count, long tickCount) {
        if (page.totalPages() != totalPages) {
            pageCounts.clear();
            totalPages = page.totalPages();
        }

        pageCounts.put(page.page(), count);
        lastCommitTick = tickCount;
        if (pageCounts.size() < totalPages) {
            return;
        }

        int actual = Math.min(ChestCounterManager.MAX_CHESTS,
                pageCounts.values().stream().mapToInt(Integer::intValue).sum());
        int tracked = manager.getChests();
        if (actual == tracked) {
            return;
        }

        manager.set(actual);
        MessageUtil.INFO.sendMessage("§fChest tracker updated: §c" + tracked + " §8→ §a" + actual
                + "§8/" + ChestCounterManager.MAX_CHESTS);
    }

    private void clearSession() {
        pageCounts.clear();
        totalPages = 0;
        lastCommitTick = 0L;
        resetObservation();
    }

    private void resetObservation() {
        observedContainerId = -1;
        observedPage = -1;
        observedCount = -1;
        stableTicks = 0;
        observedCommitted = false;
    }
}
