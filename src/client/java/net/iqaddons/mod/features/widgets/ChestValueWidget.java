package net.iqaddons.mod.features.widgets;

import net.iqaddons.mod.config.categories.KuudraGeneralConfig;
import net.iqaddons.mod.events.impl.ClientTickEvent;
import net.iqaddons.mod.hud.component.HudLine;
import net.iqaddons.mod.hud.element.HudAnchor;
import net.iqaddons.mod.hud.element.HudWidget;
import net.iqaddons.mod.model.profit.chest.ChestItemValue;
import net.iqaddons.mod.model.profit.chest.ChestValueBreakdown;
import net.iqaddons.mod.model.profit.chest.type.ChestKeyType;
import net.iqaddons.mod.model.profit.chest.type.ChestType;
import net.iqaddons.mod.utils.ChestProfitUtil;
import net.iqaddons.mod.utils.StringUtils;
import net.iqaddons.mod.utils.kuudra.CroesusMenu;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

public class ChestValueWidget extends HudWidget {

    private static final DecimalFormat COIN_FORMAT = new DecimalFormat("#,##0.00",
            DecimalFormatSymbols.getInstance(Locale.US)
    );
    private static final String PAID_CHEST_NAME = "paid chest";
    private static final int RUN_MENU_CHEST_SLOTS = 27;
    private static final int UPDATE_INTERVAL_TICKS = 5;

    public ChestValueWidget() {
        super("chestValueWidget", "Chest Value",
                148.5f, 170.72353f,
                1.0f,
                HudAnchor.TOP_LEFT
        );

        setConfigTarget(KuudraGeneralConfig.class, "chestValueWidget");
        setEnabledSupplier(() -> KuudraGeneralConfig.chestValueWidget);
        setVisibilityCondition(() -> resolveBreakdownSource() != null);

        setExampleLines(List.of(
                HudLine.of("§7Total Value: §612.503.632,21"),
                HudLine.of("§7Key Cost: §c2.671.088,58"),
                HudLine.of("§7Profit: §a+9.832.543,63"),
                HudLine.of(""),
                HudLine.of("§5Molten Bracelet§f: §6720.000,00"),
                HudLine.of("§dCrimson Essence §8x2000§f: §62.542.763,22")
        ));
    }

    @Override
    public boolean isScreenForeground() {
        return true;
    }

    @Override
    protected void onActivate() {
        subscribe(ClientTickEvent.class, event -> {
            if (!event.isNthTick(UPDATE_INTERVAL_TICKS)) return;
            updateFromCurrentChest();
        });

        updateFromCurrentChest();
    }

    private void updateFromCurrentChest() {
        List<HudLine> lines = new ArrayList<>();
        BreakdownSource source = resolveBreakdownSource();
        if (source == null) {
            setLines(lines);
            return;
        }

        ChestValueBreakdown breakdown = source.analyze();
        lines.add(HudLine.of("§7Total Value: §6" + formatCoins(breakdown.totalValue())));
        lines.add(HudLine.of("§7Key Cost: §c" + formatCoins(breakdown.keyCost())));

        String profitPrefix = breakdown.profit() >= 0 ? "§a+" : "§c-";
        lines.add(HudLine.of("§7Profit: " + profitPrefix + formatCoins(Math.abs(breakdown.profit()))));
        lines.add(HudLine.of(""));

        for (ChestItemValue item : breakdown.items()) {
            lines.add(HudLine.of(item.displayName().copy()
                    .append(Component.literal(item.count() > 1
                            ? " §8x" + item.count()
                            : ""))
                    .append(Component.literal("§f: §6" + formatCoins(item.value())))
            ));
        }

        setLines(lines);
        markDimensionsDirty();
    }

    private String formatCoins(double value) {
        synchronized (COIN_FORMAT) {
            return COIN_FORMAT.format(value);
        }
    }

    /**
     * The opened reward chest is the source of truth. Before it is opened, the
     * {@code Kuudra - <tier>} menu already lists the Paid Chest contents in its lore.
     */
    private @Nullable BreakdownSource resolveBreakdownSource() {
        if (!(mc.gui.screen() instanceof ContainerScreen screen)) {
            return null;
        }

        String title = screen.getTitle().getString();
        if (ChestType.fromString(title) != ChestType.UNKNOWN) {
            return () -> ChestProfitUtil.analyzeChest(screen.getMenu().slots);
        }

        Optional<ChestKeyType> keyType = CroesusMenu.parseRunMenuKeyType(title);
        if (keyType.isEmpty()) {
            return null;
        }

        ItemStack paidChest = findPaidChest(screen.getMenu().slots);
        if (paidChest == null) {
            return null;
        }

        return () -> ChestProfitUtil.analyzePreview(paidChest, keyType.get());
    }

    private static @Nullable ItemStack findPaidChest(@NotNull List<Slot> slots) {
        for (int index = 0; index < Math.min(RUN_MENU_CHEST_SLOTS, slots.size()); index++) {
            ItemStack stack = slots.get(index).getItem();
            if (!stack.isEmpty() && StringUtils.plainText(stack.getHoverName().getString())
                    .toLowerCase(Locale.ROOT).contains(PAID_CHEST_NAME)) {
                return stack;
            }
        }
        return null;
    }

    @FunctionalInterface
    private interface BreakdownSource {
        @NotNull ChestValueBreakdown analyze();
    }
}
