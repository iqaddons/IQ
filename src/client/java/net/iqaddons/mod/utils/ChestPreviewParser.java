package net.iqaddons.mod.utils;

import net.iqaddons.mod.manager.pricing.ItemPriceManager;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the "Contents" lore of a Kuudra reward chest button into item stacks that the
 * chest value calculators understand, so a chest can be valued before it is opened.
 */
public final class ChestPreviewParser {

    private static final String CONTENTS_HEADER = "contents";
    private static final String COST_HEADER = "cost";
    private static final Pattern QUANTITY_SUFFIX = Pattern.compile("\\s+x[\\d,]+$", Pattern.CASE_INSENSITIVE);
    private static final Pattern ENCHANTMENT_PATTERN = Pattern.compile("^(?:ENCHANTED BOOK \\()?([A-Z' ]+?) ([IVX]+)\\)?$");
    private static final Pattern NON_ID_CHARACTERS = Pattern.compile("[^A-Z0-9]+");
    private static final Map<Character, Integer> ROMAN_VALUES = Map.of('I', 1, 'V', 5, 'X', 10);
    private static final Map<String, String> ITEM_ID_REPLACEMENTS = Map.of(
            "HELLSTORM_WAND", "HELLSTORM_STAFF",
            "AURORA_STAFF", "RUNIC_STAFF"
    );

    /**
     * Kuudra books by the name shown in the chest lore, without the level. Hypixel renamed the
     * "Mana" books to "Vitality" but the Bazaar still lists them under the old ids, so the
     * display name is what decides the id. Old names stay for chests opened before the rename.
     */
    private static final Map<String, String> KUUDRA_BOOK_IDS = Map.of(
            "STRONG_VITALITY", "ENCHANTMENT_STRONG_MANA",
            "HARDENED_VITALITY", "ENCHANTMENT_HARDENED_MANA",
            "VIVACIOUS_VITALITY", "ENCHANTMENT_FEROCIOUS_MANA",
            "VAMPIRIC_VITALITY", "ENCHANTMENT_MANA_VAMPIRE",
            "STRONG_MANA", "ENCHANTMENT_STRONG_MANA",
            "HARDENED_MANA", "ENCHANTMENT_HARDENED_MANA",
            "FEROCIOUS_MANA", "ENCHANTMENT_FEROCIOUS_MANA",
            "MANA_VAMPIRE", "ENCHANTMENT_MANA_VAMPIRE",
            "FATAL_TEMPO", "ENCHANTMENT_ULTIMATE_FATAL_TEMPO",
            "INFERNO", "ENCHANTMENT_ULTIMATE_INFERNO"
    );

    private ChestPreviewParser() {
    }

    public static @NotNull List<ItemStack> parseContents(@NotNull ItemStack chestButton) {
        ItemLore lore = chestButton.get(DataComponents.LORE);
        if (lore == null) {
            return List.of();
        }

        List<ItemStack> contents = new ArrayList<>();
        boolean insideContents = false;
        for (Component line : lore.lines()) {
            String plain = StringUtils.plainText(line.getString());
            String lower = plain.toLowerCase(Locale.ROOT);
            if (!insideContents) {
                insideContents = lower.equals(CONTENTS_HEADER);
                continue;
            }

            if (plain.isEmpty() || lower.equals(COST_HEADER)) {
                break;
            }

            contents.add(createPreviewStack(line, plain));
        }
        return contents;
    }

    private static @NotNull ItemStack createPreviewStack(@NotNull Component line, @NotNull String plainName) {
        ItemStack stack = new ItemStack(Items.PAPER);
        stack.set(DataComponents.CUSTOM_NAME, line.copy());

        String itemId = resolveItemId(plainName);
        if (itemId != null) {
            CompoundTag tag = new CompoundTag();
            tag.putString("id", itemId);
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        }
        return stack;
    }

    /**
     * Returns the SkyBlock id for a preview line, or {@code null} when {@link ChestProfitUtil}
     * already resolves it from the display name (shards and mapped Kuudra drops).
     */
    private static @Nullable String resolveItemId(@NotNull String plainName) {
        String name = QUANTITY_SUFFIX.matcher(plainName).replaceFirst("")
                .replace("✪", "")
                .trim()
                .toUpperCase(Locale.ROOT);
        if (name.isEmpty() || name.endsWith(" SHARD") || isMappedDrop(name)) {
            return null;
        }

        Matcher enchantment = ENCHANTMENT_PATTERN.matcher(name);
        if (enchantment.matches()) {
            int level = parseRoman(enchantment.group(2));
            if (level > 0) {
                return resolveEnchantmentId(toId(enchantment.group(1)), level);
            }
        }

        String itemId = toId(name);
        return ITEM_ID_REPLACEMENTS.getOrDefault(itemId, itemId);
    }

    private static boolean isMappedDrop(@NotNull String name) {
        return ChestProfitUtil.KUUDRA_DROPS_NAME_TO_API_ID.keySet().stream().anyMatch(name::contains);
    }

    /**
     * Picks the Bazaar id for a book from its display name. Known Kuudra books use
     * {@link #KUUDRA_BOOK_IDS}; the id built from the name itself is still tried after it,
     * so a later id rename on Hypixel's side keeps working. The first id with a price wins.
     */
    private static @NotNull String resolveEnchantmentId(@NotNull String enchantment, int level) {
        List<String> candidates = new ArrayList<>();
        String knownId = KUUDRA_BOOK_IDS.get(enchantment);
        if (knownId != null) {
            candidates.add(knownId + "_" + level);
        }
        candidates.add("ENCHANTMENT_ULTIMATE_" + enchantment + "_" + level);
        candidates.add("ENCHANTMENT_" + enchantment + "_" + level);

        for (String id : candidates) {
            if (ItemPriceManager.get().getItemPrice(id) > 0L) {
                return id;
            }
        }
        return candidates.getFirst();
    }

    private static @NotNull String toId(@NotNull String name) {
        String id = NON_ID_CHARACTERS.matcher(name.replace("'", "")).replaceAll("_");
        int start = 0;
        int end = id.length();
        while (start < end && id.charAt(start) == '_') start++;
        while (end > start && id.charAt(end - 1) == '_') end--;
        return id.substring(start, end);
    }

    private static int parseRoman(@NotNull String numeral) {
        int total = 0;
        int previous = 0;
        for (int index = numeral.length() - 1; index >= 0; index--) {
            int value = ROMAN_VALUES.getOrDefault(numeral.charAt(index), 0);
            if (value == 0) {
                return 0;
            }

            total += value < previous ? -value : value;
            previous = Math.max(previous, value);
        }
        return total;
    }
}
