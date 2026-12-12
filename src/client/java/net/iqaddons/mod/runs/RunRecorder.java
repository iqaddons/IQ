package net.iqaddons.mod.runs;

import lombok.extern.slf4j.Slf4j;
import net.fabricmc.loader.api.FabricLoader;
import net.hypixel.modapi.HypixelModAPI;
import net.hypixel.modapi.packet.impl.clientbound.ClientboundPartyInfoPacket;
import net.hypixel.modapi.packet.impl.clientbound.event.ClientboundLocationPacket;
import net.hypixel.modapi.packet.impl.serverbound.ServerboundPartyInfoPacket;
import net.iqaddons.mod.events.EventBus;
import net.iqaddons.mod.events.impl.ClientTickEvent;
import net.iqaddons.mod.events.impl.skyblock.KuudraPhaseChangeEvent;
import net.iqaddons.mod.events.impl.skyblock.KuudraRunEndEvent;
import net.iqaddons.mod.events.impl.skyblock.PlayerFreshEvent;
import net.iqaddons.mod.events.impl.skyblock.supply.SupplyPlaceEvent;
import net.iqaddons.mod.manager.KuudraDebugManager;
import net.iqaddons.mod.model.kuudra.KuudraPhase;
import net.iqaddons.mod.utils.MessageUtil;
import net.iqaddons.mod.utils.ServerTickClock;
import net.iqaddons.mod.utils.StringUtils;
import net.iqaddons.mod.utils.TextFormatUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Collects evidence of a Kuudra run from game events and submits it to the iq-runs service when the run ends.
 * Evidence is only ever mutated under {@link #lock}; a finished run is detached before it is built.
 */
@Slf4j
public final class RunRecorder {
    public static final RunRecorder INSTANCE = new RunRecorder();

    private final Object lock = new Object();
    private final ServerTickClock serverClock = new ServerTickClock();
    private final List<EventBus.Subscription<?>> subscriptions = new ArrayList<>();
    private boolean started;
    private RunEvidence evidence;
    /** The run that just ended, still taking late pulls until it is sent ({@link #PULL_GRACE_MS}). */
    private RunEvidence closing;
    /**
     * The killing pull is attributed after the run already ended (the Rend alert waits for swings, up to
     * 1.5 s): the run is sent this long after its end so that pull is in it.
     */
    static final long PULL_GRACE_MS = 2_000;
    private long clockStartMs = -1L;
    private volatile String lastServerName = "";
    private volatile List<RunEvidence.Member> lastParty = List.of();
    /** Wall clock of the local player's last supply pickup (-1: none pending), for the placement stat. */
    private long lastPickupMs = -1L;

    private RunRecorder() {}

    public void start() {
        synchronized (lock) {
            if (started) return;
            started = true;
        }
        RunPayload.rankLookup = RankColors.get()::code;
        subscriptions.add(EventBus.subscribe(ClientTickEvent.class, this::onTick));
        subscriptions.add(EventBus.subscribe(KuudraPhaseChangeEvent.class, this::onPhaseChange));
        subscriptions.add(EventBus.subscribe(SupplyPlaceEvent.class, this::onSupplyPlace));
        subscriptions.add(EventBus.subscribe(net.iqaddons.mod.events.impl.skyblock.supply.SupplyPickupEvent.class,
                e -> { synchronized (lock) { lastPickupMs = e.pickupAt(); } }));
        subscriptions.add(EventBus.subscribe(PlayerFreshEvent.class, this::onFresh));
        subscriptions.add(EventBus.subscribe(KuudraRunEndEvent.class, this::onRunEnd));
        HypixelModAPI.getInstance().createHandler(ClientboundPartyInfoPacket.class, this::onPartyInfo);
        HypixelModAPI.getInstance().createHandler(ClientboundLocationPacket.class,
                packet -> lastServerName = packet.getServerName());
        // Location is an event packet: Hypixel only sends it to subscribers.
        HypixelModAPI.getInstance().subscribeToEventPacket(ClientboundLocationPacket.class);
    }

    public void shutdown() {
        synchronized (lock) {
            started = false;
            evidence = null;
            clockStartMs = -1L;
        }
        subscriptions.forEach(EventBus::unsubscribe);
        subscriptions.clear();
    }

    private void onTick(ClientTickEvent event) {
        // Posted once per server ping, same hook as PearlWaypointFeature.
        synchronized (lock) {
            serverClock.onServerTick(System.currentTimeMillis());
        }
    }

    private void onPhaseChange(KuudraPhaseChangeEvent event) {
        long now = System.currentTimeMillis();
        boolean requestParty = false;
        synchronized (lock) {
            boolean supplies = event.currentPhase() == KuudraPhase.SUPPLIES;
            // Debug boss sessions are never recorded: no evidence, no party request.
            if (KuudraDebugManager.get().isActive()) {
                evidence = null;
                return;
            }
            if (event.isEnteringKuudra() || (supplies && evidence == null)) {
                evidence = new RunEvidence(now);
                lastPickupMs = -1L;
                evidence.markDebug(false); // debug sessions returned above; flag captured at start
                evidence.setServerName(lastServerName);
                clockStartMs = -1L;
                requestParty = true;
            }
            if (evidence == null) return;
            if (supplies && clockStartMs < 0L) clockStartMs = serverClock.millis(now);
            evidence.addEvent(now - evidence.startedAtMs(), RunEvidence.KIND_PHASE,
                    event.previousPhase() + " -> " + event.currentPhase());
        }
        if (requestParty) requestPartyInfo();
    }

    private void onSupplyPlace(SupplyPlaceEvent event) {
        // Chat names carry color codes and rank; the plain name resolves the uuid and is what gets stored.
        RankColors.get().learn(event.playerName());
        String name = RunPayload.name(event.playerName());
        UUID uuid = resolveUuid(name);
        String self = Minecraft.getInstance().getUser().getName();
        synchronized (lock) {
            if (evidence == null) return;
            // Placement stat: same measure as Supply Placement Efficiency (own pickup to own place).
            if (lastPickupMs >= 0L && name.equalsIgnoreCase(self)) {
                evidence.addPlacement(System.currentTimeMillis() - lastPickupMs);
                lastPickupMs = -1L;
            }
            evidence.addSupplyAtSeconds(uuid, name, event.placedAt());
            evidence.addEvent(now() - evidence.startedAtMs(), RunEvidence.KIND_SUPPLY, event.originalMessage());
        }
    }

    /**
     * A Rend pull credited by the Rend Damage Alert, elapsedSeconds into phase 4. Every credited puller is kept (the
     * server only uses each submitter's own pulls and cross-checks them against the other IQs of the party).
     */
    public void recordPull(List<String> pullers, double elapsedSeconds) {
        long atMs = Math.round(elapsedSeconds * 1000.0);
        synchronized (lock) {
            RunEvidence target = evidence != null ? evidence : closing;
            if (target == null) return;
            for (String p : pullers) target.addPull(RunPayload.name(p), atMs);
        }
    }

    private void onFresh(PlayerFreshEvent event) {
        RankColors.get().learn(event.playerName());
        String name = RunPayload.name(event.playerName());
        UUID uuid = resolveUuid(name);
        synchronized (lock) {
            if (evidence == null) return;
            evidence.addFreshAtEpoch(uuid, name, event.freshAt(), event.buildingProgress());
            evidence.addEvent(event.freshAt() - evidence.startedAtMs(), RunEvidence.KIND_FRESH,
                    name + " fresh " + event.buildingProgress() + "%");
        }
    }

    private void onPartyInfo(ClientboundPartyInfoPacket packet) {
        List<RunEvidence.Member> members = new ArrayList<>();
        if (packet.isInParty()) {
            for (Map.Entry<UUID, ClientboundPartyInfoPacket.PartyMember> e : packet.getMemberMap().entrySet()) {
                members.add(new RunEvidence.Member(e.getKey(), tabName(e.getKey())));
            }
        }
        lastParty = List.copyOf(members);
        synchronized (lock) {
            if (evidence != null) evidence.setParty(members);
        }
    }

    /** Last party reported by Hypixel (read-only; used by the admin simulation). */
    public List<RunEvidence.Member> lastParty() {
        return lastParty;
    }

    /** Same friendly mod version string that real submissions carry. */
    public static String modVersion() {
        return FabricLoader.getInstance().getModContainer("iqaddons")
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");
    }

    private void onRunEnd(KuudraRunEndEvent end) {
        RunEvidence ev;
        long endedAt = System.currentTimeMillis();
        synchronized (lock) {
            ev = evidence;
            evidence = null;
            if (ev != null && clockStartMs >= 0L) ev.setServerClockMs(serverClock.millis(endedAt) - clockStartMs);
            clockStartMs = -1L;
            if (ev != null) closing = ev;
        }
        if (ev == null) return;
        Minecraft mc = Minecraft.getInstance();
        java.util.concurrent.CompletableFuture.delayedExecutor(PULL_GRACE_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
                .execute(() -> mc.execute(() -> sendRun(end, ev, endedAt)));
    }

    /** Builds and sends the run once the late pulls had time to come in (client thread). */
    private void sendRun(KuudraRunEndEvent end, RunEvidence ev, long endedAt) {
        synchronized (lock) {
            if (closing == ev) closing = null;
        }
        learnTabListColors();
        RunsRemoteConfig config = RunsClient.INSTANCE.config();
        if (!WrSettings.trackRuns() || !config.submitEnabled()) return;
        var tampered = IntegrityCheck.foreignMixin();
        if (tampered.isPresent()) {
            log.warn("IQ run not submitted: another mod changes IQ ({})", tampered.get());
            sendRawLine("§c[IQ] Run not submitted: another mod is changing IQ. Remove it to use the leaderboard.");
            return;
        }
        // Completions: every completed Infernal counts +1 for this account, whatever its time.
        if (end.isCompleted() && end.tier() == net.iqaddons.mod.model.kuudra.KuudraTier.INFERNAL && !ev.isDebug()) {
            RunsClient.INSTANCE.completion(modVersion());
        }

        User user = Minecraft.getInstance().getUser();
        String version = FabricLoader.getInstance().getModContainer("iqaddons")
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");
        ev.setParty(namedParty(ev.party(), ev.supplies(), user.getProfileId(), user.getName()));
        var payload = RunPayloadBuilder.build(end, ev, endedAt, user.getProfileId(), user.getName(), version,
                ev.isDebug(), config.sendMaxMs());
        if (payload.isEmpty()) return;

        long totalMs = end.totalDuration().toMillis();
        RunsClient.INSTANCE.submit(payload.get()).thenAccept(submit -> {
            RunsClient.SubmitResult result = submit.result();
            if (result == RunsClient.SubmitResult.BLOCKED) {
                sendRawLine(submit.message());
                return;
            }
            // Slow runs only feed the player stats: no toast for them.
            if (result == RunsClient.SubmitResult.ACCEPTED && RunsClient.INSTANCE.config().showSubmitToast()
                    && totalMs < RunsClient.INSTANCE.config().clientMaxMs()) {
                // MessageUtil.sendFormattedMessage posts to the client thread itself.
                MessageUtil.sendFormattedMessage(String.format(Locale.ROOT, "Run submitted (%.2fs)", totalMs / 1000.0));
            }
            if (result == RunsClient.SubmitResult.ACCEPTED) announcePossibleWr(totalMs);
        });
    }

    /** Posts a line that already carries its own [IQ] prefix. */
    private static void sendRawLine(String line) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null) mc.player.sendSystemMessage(net.minecraft.network.chat.Component.literal(line));
        });
    }

    /** Local only: compares the accepted run with the current holders; the verified alert comes from the server later. */
    private static void announcePossibleWr(long totalMs) {
        if (!WrSettings.possibleWrMessage()) return;
        long officialMaxMs = RunsClient.INSTANCE.config().officialMaxMs();
        if (totalMs <= 0 || officialMaxMs <= 0 || totalMs >= officialMaxMs) return;
        RunsClient.INSTANCE.records().thenAccept(reply -> {
            if (reply.status() != 200) return;
            RecordAnnounce.Category category = PossibleWr.pick(totalMs, officialMaxMs, reply.body(), WrSettings::category);
            if (category == null) return;
            String line = PossibleWr.text(category, totalMs);
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                if (mc.player != null && WrSettings.possibleWrMessage()) {
                    mc.player.sendSystemMessage(net.minecraft.network.chat.Component.literal(line));
                }
            });
        });
    }

    private static long now() {
        return System.currentTimeMillis();
    }

    private void requestPartyInfo() {
        try {
            HypixelModAPI.getInstance().sendPacket(new ServerboundPartyInfoPacket());
        } catch (Exception e) {
            log.warn("Failed to request party info for run", e);
        }
    }

    /**
     * Learns the rank color of every player in the tab list (the party is there at run end; /iq lb also calls this).
     * Only entries whose colored name is exactly the account name are learned.
     */
    public static void learnTabListColors() {
        try {
            ClientPacketListener connection = Minecraft.getInstance().getConnection();
            if (connection == null) return;
            RankColors colors = RankColors.get();
            for (PlayerInfo info : connection.getOnlinePlayers()) {
                if (info.getTabListDisplayName() == null) continue;
                String nick = StringUtils.formatPlayerNick(TextFormatUtil.toLegacyString(info.getTabListDisplayName()));
                if (StringUtils.stripFormatting(nick).equals(info.getProfile().name())) colors.learn(nick);
            }
        } catch (RuntimeException e) {
            log.debug("Failed to read tab list rank colors", e);
        }
    }

    /** Tab list name for a UUID, or empty so the server resolves it later. */
    /**
     * The party comes from Hypixel when the run starts, often before everyone loaded into the instance, so some names
     * are still empty then. Fill them at run end: own account, tab list (everyone is loaded by now), supply chat names.
     */
    public static List<RunEvidence.Member> namedParty(List<RunEvidence.Member> party, List<RunEvidence.Supply> supplies,
                                               @Nullable UUID selfUuid, String selfName) {
        List<RunEvidence.Member> out = new ArrayList<>(party.size());
        for (RunEvidence.Member m : party) {
            String name = m.name() == null ? "" : m.name();
            if (name.isEmpty() && m.uuid() != null) {
                if (m.uuid().equals(selfUuid)) name = selfName == null ? "" : selfName;
                if (name.isEmpty()) name = tabName(m.uuid());
                if (name.isEmpty()) {
                    for (RunEvidence.Supply sp : supplies) {
                        if (m.uuid().equals(sp.uuid()) && sp.name() != null && !sp.name().isEmpty()) {
                            name = sp.name();
                            break;
                        }
                    }
                }
            }
            out.add(name.equals(m.name()) ? m : new RunEvidence.Member(m.uuid(), name));
        }
        return out;
    }

    private static String tabName(UUID uuid) {
        try {
            ClientPacketListener connection = Minecraft.getInstance().getConnection();
            if (connection == null) return "";
            PlayerInfo info = connection.getPlayerInfo(uuid);
            return info == null ? "" : info.getProfile().name();
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static @Nullable UUID resolveUuid(String name) {
        if (name == null || name.isEmpty()) return null;
        try {
            ClientPacketListener connection = Minecraft.getInstance().getConnection();
            if (connection == null) return null;
            for (PlayerInfo info : connection.getOnlinePlayers()) {
                if (info.getProfile().name().equalsIgnoreCase(name)) return info.getProfile().id();
            }
        } catch (RuntimeException e) {
            // tab list changed while reading: fall back to the server resolving the name
        }
        return null;
    }
}
