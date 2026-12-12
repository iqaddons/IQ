package net.iqaddons.mod.mixin;

import net.iqaddons.mod.events.EventBus;
import net.iqaddons.mod.events.impl.PlayerSwingEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.world.InteractionHand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Posts our own left clicks at the moment they leave for the server. Hypixel never echoes our
 * swing back, so the send time is the only reference for matching our Rend pulls.
 */
@Mixin(ClientCommonPacketListenerImpl.class)
public class LocalSwingPacketMixin {

    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"))
    private void iq$onSend(Packet<?> packet, CallbackInfo ci) {
        boolean punch = packet instanceof ServerboundSwingPacket swing && swing.getHand() == InteractionHand.MAIN_HAND;
        if (!punch && !(packet instanceof ServerboundAttackPacket)) return;

        Minecraft client = Minecraft.getInstance();
        if (client.player == null || !client.isSameThread()) return;

        EventBus.post(new PlayerSwingEvent(client.player, true));
    }
}
