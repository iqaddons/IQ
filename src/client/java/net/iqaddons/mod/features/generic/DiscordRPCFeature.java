package net.iqaddons.mod.features.generic;

import dev.firstdark.rpc.enums.ActivityType;
import dev.firstdark.rpc.models.DiscordRichPresence;
import lombok.extern.slf4j.Slf4j;
import net.hypixel.modapi.HypixelModAPI;
import net.hypixel.modapi.packet.impl.clientbound.ClientboundPartyInfoPacket;
import net.hypixel.modapi.packet.impl.clientbound.event.ClientboundLocationPacket;
import net.hypixel.modapi.packet.impl.serverbound.ServerboundPartyInfoPacket;
import net.iqaddons.mod.IQConstants;
import net.iqaddons.mod.config.Configuration;
import net.iqaddons.mod.events.impl.ClientTickEvent;
import net.iqaddons.mod.events.impl.skyblock.KuudraPhaseChangeEvent;
import net.iqaddons.mod.events.impl.skyblock.KuudraRunEndEvent;
import net.iqaddons.mod.features.Feature;
import net.iqaddons.mod.integration.DiscordRPCIntegration;
import net.iqaddons.mod.integration.rpc.RpcLine;
import net.iqaddons.mod.integration.rpc.RpcProfileCache;
import net.iqaddons.mod.integration.rpc.RpcState;
import net.iqaddons.mod.integration.rpc.RpcText;
import net.iqaddons.mod.manager.KuudraStateManager;
import net.iqaddons.mod.model.kuudra.KuudraPhase;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Slf4j
public class DiscordRPCFeature extends Feature {

    private static final String KUUDRA_NET_URL = "https://kuudra.net";
    private static final String KUUDRA_NET_LABEL = "kuudra.net";
    private static final String PROFILE_LABEL = "My profile";

    private static final long INACTIVITY_TIMEOUT_MS = 5 * 60 * 1000L;

    private static final int INACTIVITY_CHECK_TICKS = 100;

    /** Run end to profile request: the run is sent after a 2 s grace, then the server needs a moment. */
    private static final long RUN_END_REFRESH_DELAY_MS = 10_000L;

    private final KuudraStateManager stateManager = KuudraStateManager.get();

    private final AtomicInteger sessionRuns = new AtomicInteger(0);
    private final AtomicInteger partySize = new AtomicInteger(1);

    private volatile long lastRunCompletedAt = 0L;
    private volatile long sessionStartEpochSecond = 0L;
    private volatile long runStartEpochSecond = 0L;

    private volatile boolean presenceActive = false;
    private volatile boolean insideKuudra = false;
    private volatile boolean onKuudraIsland = false;

    public DiscordRPCFeature() {
        super("discord_rpc", "Discord RPC", () -> Configuration.discordRichPresence);
    }

    @Override
    protected void onActivate() {
        subscribe(KuudraPhaseChangeEvent.class, this::onPhaseChange);
        subscribe(KuudraRunEndEvent.class, this::onRunEnd);
        subscribe(ClientTickEvent.class, this::onTick);

        HypixelModAPI.getInstance().createHandler(ClientboundPartyInfoPacket.class, this::onPartyInfoReceived);
        HypixelModAPI.getInstance().createHandler(ClientboundLocationPacket.class,
                packet -> Minecraft.getInstance().execute(() -> onLocation(packet)));
        // Location is an event packet: Hypixel only sends it to subscribers.
        HypixelModAPI.getInstance().subscribeToEventPacket(ClientboundLocationPacket.class);

        if (stateManager.phase().isInRun()) {
            startSession();
            insideKuudra = true;
            updatePresenceInKuudra();
        }

        log.info("Kuudra Discord RPC feature activated");
    }

    @Override
    protected void onDeactivate() {
        clearAndDisconnect();
        resetState();
        RpcProfileCache.INSTANCE.clear();
        log.info("Kuudra Discord RPC feature deactivated");
    }

    private void onPhaseChange(@NotNull KuudraPhaseChangeEvent event) {
        KuudraPhase current = event.currentPhase();
        KuudraPhase previous = event.previousPhase();

        if (!previous.isInRun() && current.isInRun()) {
            insideKuudra = true;
            runStartEpochSecond = System.currentTimeMillis() / 1000;
            if (!presenceActive) startSession();

            requestPartyInfo();
            updatePresenceInKuudra();
            return;
        }

        if (previous.isInRun() && !current.isInRun()) {
            insideKuudra = false;
            updatePresenceLobby();
            return;
        }

        if (current.isInRun()) {
            updatePresenceInKuudra();
        }
    }

    private void onRunEnd(@NotNull KuudraRunEndEvent event) {
        if (event.isCompleted()) {
            sessionRuns.incrementAndGet();
            lastRunCompletedAt = System.currentTimeMillis();
        }

        insideKuudra = false;
        requestPartyInfo();
        updatePresenceLobby();
        // The run reaches the server ~2 s after the end (late pulls), so ask for the profile after that.
        CompletableFuture.delayedExecutor(RUN_END_REFRESH_DELAY_MS, TimeUnit.MILLISECONDS)
                .execute(() -> Minecraft.getInstance().execute(() -> {
                    if (presenceActive) RpcProfileCache.INSTANCE.refresh(this::refreshPresence, true);
                }));
    }

    /** Crimson Isle or Kuudra: show the lobby presence before the first run and keep it while there. */
    private void onLocation(@NotNull ClientboundLocationPacket packet) {
        if (!isActive()) return;
        boolean here = RpcText.isKuudraLocation(packet.getMode().orElse(null), packet.getMap().orElse(null));
        boolean wasHere = onKuudraIsland;
        onKuudraIsland = here;
        if (here && !presenceActive) {
            startSession();
            if (!insideKuudra) updatePresenceLobby();
        } else if (!here && wasHere && presenceActive) {
            // Left for elsewhere: the usual inactivity timeout starts now.
            lastRunCompletedAt = System.currentTimeMillis();
        }
    }

    private void onTick(@NotNull ClientTickEvent event) {
        if (!event.isInGame() || !event.isNthTick(INACTIVITY_CHECK_TICKS)) return;

        if (!insideKuudra && !onKuudraIsland && presenceActive && lastRunCompletedAt > 0) {
            long elapsed = System.currentTimeMillis() - lastRunCompletedAt;
            if (elapsed >= INACTIVITY_TIMEOUT_MS) {
                log.info("No Kuudra runs in 5 minutes — hiding Discord RPC");
                clearAndDisconnect();
            }
        }
    }

    private void onPartyInfoReceived(@NotNull ClientboundPartyInfoPacket packet) {
        log.info(packet.toString());
        if (packet.isInParty()) partySize.set(packet.getMembers().size());
        else partySize.set(1);

        log.debug("Party size updated: {}", partySize.get());
        if (!insideKuudra && presenceActive) {
            updatePresenceLobby();
        }
    }

    private void startSession() {
        sessionStartEpochSecond = System.currentTimeMillis() / 1000;
        lastRunCompletedAt = System.currentTimeMillis();
        presenceActive = true;

        DiscordRPCIntegration.INSTANCE.connect(IQConstants.DISCORD_RPC_ID);

        requestPartyInfo();
        RpcProfileCache.INSTANCE.refresh(this::refreshPresence);
        log.info("Discord RPC session started");
    }

    private void clearAndDisconnect() {
        presenceActive = false;
        DiscordRPCIntegration.INSTANCE.clearPresence();
        DiscordRPCIntegration.INSTANCE.shutdown();
    }

    private void updatePresenceInKuudra() {
        if (stateManager.phase() == KuudraPhase.NONE) return;
        refreshPresence();
    }

    private void updatePresenceLobby() {
        refreshPresence();
    }

    /** Builds the presence from the configured lines; read config each time so changes apply on the next update. */
    private void refreshPresence() {
        if (!presenceActive) return;
        KuudraPhase phase = stateManager.phase();
        boolean inRun = insideKuudra && phase != KuudraPhase.NONE;
        var tier = stateManager.context().tier();

        RpcState state = new RpcState(
                inRun ? tier.getDisplayName() : null,
                inRun ? phase.getDisplayName() : null,
                sessionRuns.get(), partySize.get(), RpcProfileCache.INSTANCE.current());

        RpcLine first = inRun ? Configuration.rpcRunLine1 : Configuration.rpcLobbyLine1;
        RpcLine second = inRun ? Configuration.rpcRunLine2 : Configuration.rpcLobbyLine2;
        String details = RpcText.clamp(RpcText.line(first, state));
        String line2 = RpcText.clamp(RpcText.line(second, state));
        if (details == null && line2 == null) {
            // Nothing configured has data: fall back to the default pair for this state.
            details = RpcText.clamp(RpcText.line(inRun ? RpcLine.Tier : RpcLine.SessionRuns, state));
            line2 = RpcText.clamp(RpcText.line(inRun ? RpcLine.Phase : RpcLine.Party, state));
        }
        String imageText = RpcText.clamp(RpcText.line(Configuration.rpcImageText, state));

        var builder = DiscordRichPresence.builder()
                .details(details)
                .state(line2)
                .largeImageKey("logo")
                .largeImageText(imageText != null ? imageText : "IQ Addons")
                .activityType(inRun ? ActivityType.COMPETING : ActivityType.PLAYING)
                .button(DiscordRichPresence.RPCButton.of(KUUDRA_NET_LABEL, KUUDRA_NET_URL));

        if (inRun) {
            builder.smallImageKey(tier.getAssetCode()).smallImageText(tier.getDisplayName());
        } else {
            builder.smallImageKey("skyblock").smallImageText("SkyBlock");
        }
        if (Configuration.rpcShowTimer) {
            builder.startTimestamp(inRun ? runStartEpochSecond : sessionStartEpochSecond);
        }
        UUID self = Minecraft.getInstance().getUser().getProfileId();
        if (Configuration.rpcProfileButton && self != null) {
            builder.button(DiscordRichPresence.RPCButton.of(PROFILE_LABEL, KUUDRA_NET_URL + "/player.html?uuid=" + self));
        }

        DiscordRPCIntegration.INSTANCE.updatePresence(builder.build());
    }

    private void resetState() {
        sessionRuns.set(0);
        partySize.set(1);

        lastRunCompletedAt = 0L;
        sessionStartEpochSecond = 0L;

        presenceActive = false;
        insideKuudra = false;
        onKuudraIsland = false;
    }

    private void requestPartyInfo() {
        try {
            HypixelModAPI.getInstance().sendPacket(new ServerboundPartyInfoPacket());
        } catch (Exception e) {
            log.warn("Failed to request party info", e);
        }
    }
}