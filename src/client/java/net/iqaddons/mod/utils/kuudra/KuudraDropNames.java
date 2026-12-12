package net.iqaddons.mod.utils.kuudra;

import net.iqaddons.mod.utils.ChestProfitUtil;
import net.iqaddons.mod.utils.StringUtils;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import org.jetbrains.annotations.NotNull;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Names a Kuudra chest item the way Hypixel writes it in chat and in the chest preview lore,
 * e.g. "burning kuudra core" or "enchanted book (inferno i)". All names are lower case,
 * without formatting and without a trailing " xN".
 */
public final class KuudraDropNames {

    private static final String ENCHANTED_BOOK = "enchanted book";
    private static final Pattern QUANTITY_SUFFIX = Pattern.compile("\\s+x[\\d,]+$", Pattern.CASE_INSENSITIVE);
    private static final int BOOK_LORE_LINES_CHECKED = 3;
    private static final String[] ROMAN = {"", "i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x"};

    private KuudraDropNames() {
    }

    /** Lower case, plain, no "✪", no trailing " xN". */
    public static @NotNull String normalize(@NotNull String name) {
        String plain = StringUtils.plainText(name).replace("✪", "").trim();
        return QUANTITY_SUFFIX.matcher(plain).replaceFirst("").trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Every name the stack may go by. A book is also named "enchanted book (&lt;enchant&gt;)"
     * from its lore and from its enchantment data, because the chest shows only "Enchanted Book".
     */
    public static @NotNull Set<String> candidateNames(@NotNull ItemStack stack) {
        Set<String> names = new LinkedHashSet<>();
        if (stack.isEmpty()) return names;

        String name = normalize(stack.getHoverName().getString());
        if (name.isEmpty()) return names;
        names.add(name);
        if (!name.equals(ENCHANTED_BOOK)) return names;

        List<String> lore = ChestProfitUtil.getLoreLines(stack);
        for (int index = 0; index < Math.min(BOOK_LORE_LINES_CHECKED, lore.size()); index++) {
            String line = normalize(lore.get(index));
            if (!line.isEmpty()) {
                names.add(ENCHANTED_BOOK + " (" + line + ")");
            }
        }

        CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
        if (customData != null) {
            CompoundTag tag = customData.copyTag();
            tag.getCompound("enchantments").ifPresent(enchants -> {
                for (String enchant : enchants.keySet()) {
                    int level = enchants.getInt(enchant).orElse(0);
                    if (level <= 0 || level >= ROMAN.length) continue;
                    String readable = enchant.toLowerCase(Locale.ROOT).replaceFirst("^ultimate_", "").replace('_', ' ');
                    names.add(ENCHANTED_BOOK + " (" + readable + " " + ROMAN[level] + ")");
                }
            });
        }
        return names;
    }

    /** True when any name of the stack is, or contains, the given normalized name. */
    public static boolean matches(@NotNull ItemStack stack, @NotNull String normalizedName) {
        if (normalizedName.isEmpty()) return false;
        for (String candidate : candidateNames(stack)) {
            if (candidate.equals(normalizedName) || candidate.contains(normalizedName)) {
                return true;
            }
        }
        return false;
    }
}
