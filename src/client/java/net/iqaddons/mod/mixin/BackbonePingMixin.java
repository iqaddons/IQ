package net.iqaddons.mod.mixin;

import io.netty.channel.ChannelHandlerContext;
import net.iqaddons.mod.events.EventBus;
import net.iqaddons.mod.events.impl.BackboneTickEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Connection.class)
public class BackbonePingMixin {

    // Pings inside a bundle arrive here as one BundlePacket, so only standalone pings are counted.
    @Inject(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"))
    private void iq$onStandalonePing(ChannelHandlerContext context, Packet<?> packet, CallbackInfo ci) {
        if (packet instanceof ClientboundPingPacket pingPacket && pingPacket.getId() != 0) {
            Minecraft.getInstance().execute(() -> EventBus.post(new BackboneTickEvent()));
        }
    }
}
