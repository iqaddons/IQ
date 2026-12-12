package net.iqaddons.mod.events.impl;

import net.iqaddons.mod.events.Event;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.NotNull;

/**
 * A main-hand swing (left click) by a player.
 *
 * <p>For teammates it is posted when their swing animation packet is handled, in packet order with
 * the rest of the world updates. For the local player it is posted when the punch/attack packet is
 * sent to the server, which is the moment the server-side action actually starts.
 *
 * @param local true for our own swing
 */
public record PlayerSwingEvent(
        @NotNull Player player,
        boolean local
) implements Event {
}
