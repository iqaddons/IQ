package net.iqaddons.mod.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.iqaddons.mod.manager.BackboneAlertManager;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import io.netty.channel.ChannelHandlerContext;

import java.util.List;

/** The Backbone Alert counts standalone server pings only, never pings inside a bundle. */
public final class BackboneAlertClockTest implements FabricClientGameTest {

    @Override
    public void runTest(ClientGameTestContext context) {
        if (Boolean.getBoolean("iq.test.packaged")) return;
        try (var world = context.worldBuilder().create()) {
            context.runOnClient(client -> {
                var manager = BackboneAlertManager.get();
                var connection = client.getConnection().getConnection();
                try {
                    manager.startBackboneTimer(20);
                    for (int i = 0; i < 5; i++) {
                        receive(connection, new ClientboundBundlePacket(List.of(new ClientboundPingPacket(7))));
                    }
                    check(manager.getTicksRemaining() == 20,
                            "Bundled pings must not advance the timer, remaining=" + manager.getTicksRemaining());

                    receive(connection, new ClientboundPingPacket(7));
                    check(manager.getTicksRemaining() == 19,
                            "A standalone ping must advance the timer by one tick, remaining=" + manager.getTicksRemaining());

                    receive(connection, new ClientboundPingPacket(0));
                    check(manager.getTicksRemaining() == 19, "Ping id 0 must not advance the timer");

                    for (int i = 0; i < 19; i++) receive(connection, new ClientboundPingPacket(7));
                    check(manager.isRendActive(), "Rend must trigger after exactly 20 standalone pings");
                } finally {
                    manager.reset();
                }
            });
        }
    }

    private static void receive(Connection connection, Packet<?> packet) {
        try {
            var method = Connection.class.getDeclaredMethod("channelRead0", ChannelHandlerContext.class, Packet.class);
            method.setAccessible(true);
            method.invoke(connection, null, packet);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
