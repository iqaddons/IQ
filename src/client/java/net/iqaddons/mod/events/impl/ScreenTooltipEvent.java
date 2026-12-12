package net.iqaddons.mod.events.impl;

import net.iqaddons.mod.events.Event;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.List;

public record ScreenTooltipEvent(
        @NotNull AbstractContainerScreen<?> screen,
        @NotNull ItemStack stack,
        @NotNull List<Component> tooltip
) implements Event {
}
