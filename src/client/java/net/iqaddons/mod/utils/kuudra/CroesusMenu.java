package net.iqaddons.mod.utils.kuudra;

import net.iqaddons.mod.model.profit.chest.type.ChestKeyType;
import net.iqaddons.mod.utils.ChestProfitUtil;
import net.iqaddons.mod.utils.StringUtils;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared knowledge about the Croesus / Vesuvius treasure menus, so Auto Croesus,
 * the Chest Tracker and the NPC auto open all read the menu the same way.
 */
public final class CroesusMenu {

    public static final List<Integer> RUN_SLOTS = List.of(
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34,
            37, 38, 39, 40, 41, 42, 43
    );

    private static final Set<String> TREASURE_NPC_NAMES = Set.of("croesus", "vesuvius");
    private static final Pattern PAGED_TITLE_PATTERN = Pattern.compile("^\\((\\d+)/(\\d+)\\)\\s*(croesus|vesuvius)$");
    private static final Pattern RUN_MENU_TITLE_PATTERN = Pattern.compile("^kuudra - (basic|hot|burning|fiery|infernal)$");
    private static final String KUUDRA_RUN_NAME = "kuudra's hollow";
    private static final String UNOPENED_RUN_LORE = "Chests expire in";
    private static final int PLAYER_INVENTORY_SLOTS = 36;

    private CroesusMenu() {
    }

    public static boolean isTreasureMenuTitle(@NotNull String title) {
        String normalized = normalize(title);
        return normalized.contains("croesus") || normalized.contains("vesuvius");
    }

    /**
     * Parses titles such as {@code (1/3) Croesus}. A title without the page prefix is a single page menu.
     */
    public static @NotNull Optional<Page> parsePage(@NotNull String title) {
        String normalized = normalize(title);
        if (TREASURE_NPC_NAMES.contains(normalized)) {
            return Optional.of(new Page(1, 1));
        }

        Matcher matcher = PAGED_TITLE_PATTERN.matcher(normalized);
        if (!matcher.matches()) {
            return Optional.empty();
        }

        try {
            int page = Integer.parseInt(matcher.group(1));
            int totalPages = Integer.parseInt(matcher.group(2));
            if (page < 1 || totalPages < 1 || page > totalPages) {
                return Optional.empty();
            }

            return Optional.of(new Page(page, totalPages));
        } catch (NumberFormatException ignored) {
            return Optional.empty();
        }
    }

    /** Key tier of a {@code Kuudra - <tier>} run menu, the one listing the Free and Paid chests. */
    public static @NotNull Optional<ChestKeyType> parseRunMenuKeyType(@NotNull String title) {
        Matcher matcher = RUN_MENU_TITLE_PATTERN.matcher(normalize(title));
        return matcher.matches()
                ? Optional.of(ChestKeyType.parseKeyType(matcher.group(1)))
                : Optional.empty();
    }

    public static boolean isTreasureNpcName(@NotNull String name) {
        return TREASURE_NPC_NAMES.contains(normalize(name));
    }

    public static boolean isKuudraRun(@NotNull ItemStack stack) {
        return !stack.isEmpty() && normalize(stack.getHoverName().getString()).contains(KUUDRA_RUN_NAME);
    }

    public static boolean hasChestsToOpen(@NotNull ItemStack stack) {
        return isKuudraRun(stack) && loreContains(stack, UNOPENED_RUN_LORE);
    }

    public static int countRunsWithChests(@NotNull AbstractContainerMenu menu) {
        int count = 0;
        for (int slotIndex : RUN_SLOTS) {
            if (slotIndex >= menu.slots.size()) continue;

            Slot slot = menu.slots.get(slotIndex);
            if (slot.hasItem() && hasChestsToOpen(slot.getItem())) {
                count++;
            }
        }
        return count;
    }

    /** True once the server has filled the menu: any non-empty slot in the container part. */
    public static boolean isLoaded(@NotNull AbstractContainerMenu menu) {
        int containerSlots = Math.max(0, menu.slots.size() - PLAYER_INVENTORY_SLOTS);
        for (int slotIndex = 0; slotIndex < containerSlots; slotIndex++) {
            if (menu.slots.get(slotIndex).hasItem()) {
                return true;
            }
        }
        return false;
    }

    public static boolean loreContains(@NotNull ItemStack stack, @NotNull String needle) {
        for (String line : ChestProfitUtil.getLoreLines(stack)) {
            if (StringUtils.stripFormatting(line).contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static @NotNull String normalize(@NotNull String text) {
        return StringUtils.plainText(text).toLowerCase(Locale.ROOT);
    }

    public record Page(int page, int totalPages) {
    }
}
