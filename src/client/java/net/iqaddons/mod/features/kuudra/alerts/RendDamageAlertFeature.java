package net.iqaddons.mod.features.kuudra.alerts;

import lombok.extern.slf4j.Slf4j;
import net.iqaddons.mod.config.categories.PhaseFourConfig;
import net.iqaddons.mod.events.impl.ClientTickEvent;
import net.iqaddons.mod.events.impl.EntityTrackingUpdateEvent;
import net.iqaddons.mod.events.impl.PlayerSwingEvent;
import net.iqaddons.mod.events.impl.SoundReceivedEvent;
import net.iqaddons.mod.events.impl.skyblock.KuudraPhaseChangeEvent;
import net.iqaddons.mod.features.KuudraFeature;
import net.iqaddons.mod.model.kuudra.KuudraPhase;
import net.iqaddons.mod.utils.EntityDetectorUtil;
import net.iqaddons.mod.utils.KuudraLocationUtil;
import net.iqaddons.mod.utils.MessageUtil;
import net.iqaddons.mod.utils.ServerUtils;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.cubemob.MagmaCube;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Slf4j
public class RendDamageAlertFeature extends KuudraFeature {

    private static final float MIN_REND_DAMAGE = 1666f;
    private static final float DAMAGE_MULTIPLIER = 9600f;
    private static final float BOSS_HEALTH_CAP = 25_000f;
    private static final double IGNORE_Y_THRESHOLD = 30.0;
    private static final double MIN_TRACKING_SECONDS = 1.2;

    /** Swings farther than this from Kuudra cannot be Rend pulls on it. */
    private static final double MAX_PULL_DISTANCE = 40.0;
    /** A new Bonemerang stand this close to a player was thrown by them. */
    private static final double BONE_THROWER_DISTANCE = 5.0;
    /** One click can send both an attack and a punch packet; keep a single swing for it. */
    private static final long LOCAL_SWING_DEDUPE_MS = 40;
    /** How long a teammate's Rend bow sighting makes a swing with another item a weak candidate. */
    private static final long REND_BOW_MEMORY_MS = 5_000;
    /** How long a teammate's swing waits for their held item to turn into the Rend bow. */
    private static final long ITEM_CHECK_MS = 150;
    private static final String UNKNOWN_PULLER = "Someone";
    private static final Pattern DAMAGE_TAG_PATTERN = Pattern.compile("^\\W*\\d[\\d,.]{2,}");
    private static final Pattern BONEMERANG_PATTERN = Pattern.compile("bonemerang", Pattern.CASE_INSENSITIVE);
    private static final Pattern REND_PATTERN = Pattern.compile("\\brend\\b", Pattern.CASE_INSENSITIVE);

    private final RendPullAttributor attributor = new RendPullAttributor();
    private final Map<UUID, Boolean> holdingBone = new HashMap<>();
    private final Set<Integer> seenBoneStands = new HashSet<>();

    private final Map<UUID, Long> lastRendBowSeen = new HashMap<>();
    private final ArrayDeque<RejectedSwing> rejectedSwings = new ArrayDeque<>();

    private volatile float lastKuudraHealth = BOSS_HEALTH_CAP - 1f;
    private volatile boolean finalCheckProcessed;
    private long serverTick;
    private boolean hasLocalSwing;
    private long lastLocalSwingMs;

    private final List<PendingItemSwing> pendingItemSwings = new ArrayList<>();

    /** Recent damage tags, sounds and item swaps: logged around each pull to find better signals. */
    private final ArrayDeque<Signal> signals = new ArrayDeque<>();
    private final Set<Integer> seenTags = new HashSet<>();
    private final Map<UUID, Item> lastHeldItem = new HashMap<>();

    private record Signal(long timeMs, String text) {}

    private record RejectedSwing(String name, long timeMs, String reason) {}

    private record PendingItemSwing(Player player, String name, long timeMs, long tick, String itemAtSwing) {}

    public RendDamageAlertFeature() {
        super(
                "rendDamageAlert",
                "Rend Damage Alert",
                // Also runs with the alert off: the Kuudra leaderboard measures every pull (Avg Pull Time),
                // whatever the player turned on. The config only decides what shows in chat.
                () -> PhaseFourConfig.rendDamageAlert || net.iqaddons.mod.runs.WrSettings.trackRuns(),
                KuudraPhase.BOSS,
                KuudraPhase.COMPLETED
        );
    }

    @Override
    protected void onKuudraActivate() {
        resetState();
        attributor.setPingEstimate(estimatePingMs());

        subscribe(ClientTickEvent.class, this::onTick);
        subscribe(EntityTrackingUpdateEvent.class, this::onEntityUpdate);
        subscribe(PlayerSwingEvent.class, this::onSwing);
        subscribe(SoundReceivedEvent.class, this::onSound);
    }

    @Override
    protected void onKuudraDeactivate() {
        // COMPLETED is not an in-run phase, so BOSS -> COMPLETED deactivates the feature before
        // onPhaseChange ever sees it: the end of the fight is handled here.
        boolean completed = currentPhase() == KuudraPhase.COMPLETED;
        // Read now: by the time the task below runs the run has ended and the phase times are cleared,
        // which made the final check give up (time 0) and lose the killing pull.
        double bossSeconds = getBossPhaseSeconds();
        // The phase can change on the network thread, while swings and drops run on the main one.
        mc.execute(() -> {
            if (completed && !finalCheckProcessed) {
                performFinalCheck(true, bossSeconds);
            }
            flushPulls(true);
            resetState();
        });
    }

    @Override
    protected void onPhaseChange(@NotNull KuudraPhaseChangeEvent event) {
        // Evaluate exactly when BOSS closes; completion implies the boss died.
        if (event.previousPhase() == KuudraPhase.BOSS && event.currentPhase() == KuudraPhase.COMPLETED) {
            finalCheckProcessed = true;
            performFinalCheck(true, event.phaseDurationMillis() / 1000.0);
            flushPulls(true);
            return;
        }

        if (event.currentPhase() == KuudraPhase.NONE) {
            resetState();
        }
    }

    private void performFinalCheck(boolean forceBossDead, Double fixedTimeSeconds) {
        if (mc.player == null) return;
        if (!forceBossDead && mc.player.getY() > IGNORE_Y_THRESHOLD) return;

        double timeSeconds = fixedTimeSeconds != null
                ? fixedTimeSeconds
                : getBossPhaseSeconds();
        if (timeSeconds < MIN_TRACKING_SECONDS) return;

        float currentHealth = forceBossDead ? 0f : currentKuudraHealth();
        if (currentHealth > BOSS_HEALTH_CAP) return;

        float diff = Math.max(0f, lastKuudraHealth - currentHealth);
        lastKuudraHealth = currentHealth;
        if (diff > MIN_REND_DAMAGE) {
            attributor.onFinalDrop(diff, nowMs(), serverTick, timeSeconds);
            log.debug("Rend pull detected on final check: raw={} forceBossDead={}", diff, forceBossDead);
        }
    }

    private void onTick(@NotNull ClientTickEvent event) {
        serverTick = event.tickCount();
        if (!event.isInGame() || mc.player == null) {
            return;
        }

        if (currentPhase() == KuudraPhase.BOSS) {
            trackBonemerangThrows();
            resolvePendingItemSwings();
            if (event.isNthTick(20)) {
                attributor.setPingEstimate(estimatePingMs());
            }
        }

        // Health normally arrives through entity updates; this keeps the old per-tick path as a fallback.
        LivingEntity kuudra = currentKuudra();
        if (kuudra != null) {
            checkHealth(kuudra.getHealth());
        }

        flushPulls(false);
    }

    private void onEntityUpdate(@NotNull EntityTrackingUpdateEvent event) {
        if (event.entity() instanceof ArmorStand stand) {
            recordDamageTag(stand);
            return;
        }
        if (!(event.entity() instanceof MagmaCube cube) || cube != currentKuudra()) return;
        checkHealth(cube.getHealth());
    }

    private void recordDamageTag(@NotNull ArmorStand stand) {
        Component name = stand.getCustomName();
        if (name == null || currentPhase() != KuudraPhase.BOSS) return;
        String text = name.getString();
        if (!DAMAGE_TAG_PATTERN.matcher(text).find() || !seenTags.add(stand.getId())) return;
        addSignal("tag " + text);
    }

    private void onSound(@NotNull SoundReceivedEvent event) {
        if (!mc.isSameThread() || currentPhase() != KuudraPhase.BOSS) return;
        addSignal("sound " + event.packet().getSound().value().location().getPath()
                + "@" + String.format(Locale.ROOT, "%.2f", event.packet().getPitch()));
    }

    private void addSignal(@NotNull String text) {
        signals.addLast(new Signal(nowMs(), text));
        while (signals.size() > 400) signals.removeFirst();
    }

    private @NotNull String signalsNear(long timeMs) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Signal signal : signals) {
            long delta = timeMs - signal.timeMs();
            if (delta < -150 || delta > 350) continue;
            counts.merge(signal.text().startsWith("sound") ? signal.text() : signal.text() + " " + delta + "ms", 1, Integer::sum);
        }
        return counts.toString();
    }

    /** Reads health straight from the entity, at the packet that changed it. */
    private void checkHealth(float rawHealth) {
        if (mc.player == null || mc.player.getY() > IGNORE_Y_THRESHOLD) return;

        float currentHealth = Math.max(0f, rawHealth);
        if (currentHealth > BOSS_HEALTH_CAP) return;

        double timeSeconds = getBossPhaseSeconds();
        if (timeSeconds < MIN_TRACKING_SECONDS) {
            // Keep baseline synced until tracking window opens to avoid inflated first diff.
            lastKuudraHealth = currentHealth;
            return;
        }

        float diff = Math.max(0f, lastKuudraHealth - currentHealth);
        lastKuudraHealth = currentHealth;
        if (diff > MIN_REND_DAMAGE) {
            onRendDrop(diff, timeSeconds);
            log.debug("Rend pull detected: raw={}", diff);
        }
    }

    private void onRendDrop(float diff, double timeSeconds) {
        // Pullers are always worked out (the leaderboard needs them); SOMEONE only changes the chat line.
        attributor.onDrop(diff, nowMs(), serverTick, timeSeconds);
    }

    private void onSwing(@NotNull PlayerSwingEvent event) {
        if (currentPhase() != KuudraPhase.BOSS) return;

        Player player = event.player();
        // NPCs such as Elle are player entities too; only real accounts have version 4 UUIDs.
        if (player.getUUID().version() != 4) return;

        String name = player.getName().getString();
        long now = nowMs();
        if (event.local()) {
            if (hasLocalSwing && now - lastLocalSwingMs < LOCAL_SWING_DEDUPE_MS) return;
            hasLocalSwing = true;
            lastLocalSwingMs = now;
        }

        // The server sends a swing at once but the held item only at the end of its tick, so a
        // teammate's swing is judged by the item they hold a moment later.
        ItemStack held = player.getMainHandItem();
        if (event.local() && !isRendWeapon(held)) {
            rejectSwing(name, now, "item " + describeItem(held));
            return;
        }

        LivingEntity kuudra = currentKuudra();
        if (kuudra != null && player.distanceToSqr(kuudra) > MAX_PULL_DISTANCE * MAX_PULL_DISTANCE) {
            rejectSwing(name, now, "far " + Math.round(Math.sqrt(player.distanceToSqr(kuudra))) + "m");
            return;
        }

        // A Rend weapon at the swing (Terminator or Bonemerang) is the click itself. Bone pullers swap
        // away right after, so their item must not be judged a moment later.
        if (!event.local() && !isRendWeapon(held)) {
            pendingItemSwings.add(new PendingItemSwing(player, name, now, serverTick, describeItem(held)));
            return;
        }

        // Earlier swings of the same player must reach the attributor first.
        resolvePendingItemSwings();
        attributor.onSwing(name, event.local(), isRendWeapon(held), now, serverTick);
    }

    /**
     * Rend Swap (ours and other mods') goes slayer weapon -> Terminator -> click inside one tick, so
     * the swing arrives while the old item still shows. It counts as a Rend swing if a Rend weapon
     * appears within {@link #ITEM_CHECK_MS}. Otherwise a player seen with one lately is kept only as
     * a weak candidate.
     */
    private void resolvePendingItemSwings() {
        long now = nowMs();
        Iterator<PendingItemSwing> iterator = pendingItemSwings.iterator();
        while (iterator.hasNext()) {
            PendingItemSwing pending = iterator.next();
            ItemStack held = pending.player().getMainHandItem();
            boolean expired = now - pending.timeMs() >= ITEM_CHECK_MS || pending.player().isRemoved();
            if (isRendWeapon(held)) {
                attributor.onSwing(pending.name(), false, true, pending.timeMs(), pending.tick());
            } else if (expired) {
                Long bowSeen = lastRendBowSeen.get(pending.player().getUUID());
                if (bowSeen != null && now - bowSeen <= REND_BOW_MEMORY_MS) {
                    attributor.onSwing(pending.name(), false, false, pending.timeMs(), pending.tick());
                } else {
                    rejectSwing(pending.name(), pending.timeMs(), "item " + pending.itemAtSwing());
                }
            } else {
                continue;
            }
            iterator.remove();
        }
    }

    private void rejectSwing(@NotNull String name, long now, @NotNull String reason) {
        rejectedSwings.addLast(new RejectedSwing(name, now, reason));
        while (rejectedSwings.size() > 32) rejectedSwings.removeFirst();
    }

    private @NotNull String rejectedNear(long timeMs) {
        StringBuilder sb = new StringBuilder();
        for (RejectedSwing swing : rejectedSwings) {
            long delta = timeMs - swing.timeMs();
            if (delta < -200 || delta > 1_000) continue;
            if (!sb.isEmpty()) sb.append(", ");
            sb.append(swing.name()).append("[").append(swing.reason()).append(" ").append(delta).append("ms]");
        }
        return sb.toString();
    }

    private static @NotNull String describeItem(@NotNull ItemStack stack) {
        if (stack.isEmpty()) return "empty";
        String name = stack.getHoverName().getString();
        return name.length() > 24 ? name.substring(0, 24) : name;
    }

    /**
     * Arms players that just threw a Bonemerang. Two signals, because Rend swap macros can swap
     * the bone out inside one tick and the held item is then never sent to us:
     * the bone showing up in their hand, and a new bone stand spawning next to them.
     */
    private void trackBonemerangThrows() {
        if (mc.level == null) return;
        long now = nowMs();

        for (Player player : mc.level.players()) {
            if (isRendWeapon(player.getMainHandItem())) {
                lastRendBowSeen.put(player.getUUID(), now);
            }

            boolean holding = isBonemerang(player.getMainHandItem());
            Boolean wasHolding = holdingBone.put(player.getUUID(), holding);
            if (holding && !Boolean.TRUE.equals(wasHolding)) {
                attributor.arm(player.getName().getString(), now);
                log.info("[Rend] armed {} (bone in hand)", player.getName().getString());
            }
        }

        for (Player player : mc.level.players()) {
            ItemStack held = player.getMainHandItem();
            Item last = lastHeldItem.put(player.getUUID(), held.getItem());
            if (player == mc.player || last == null || last == held.getItem() || !isRendWeapon(held)) continue;
            if (player.getUUID().version() != 4) continue;

            // A click whose swing animation the server swallowed still shows as a swap to the weapon.
            addSignal("swap " + player.getName().getString() + " to " + describeItem(held));
            attributor.onSwing(player.getName().getString(), false, false, now, serverTick);
        }

        for (ArmorStand stand : EntityDetectorUtil.getAllArmorStands()) {
            if (!stand.getMainHandItem().is(Items.BONE) || !seenBoneStands.add(stand.getId())) continue;

            Player thrower = nearestPlayer(stand, BONE_THROWER_DISTANCE);
            if (thrower != null) {
                attributor.arm(thrower.getName().getString(), now);
                log.info("[Rend] armed {} (bone stand)", thrower.getName().getString());
            }
        }
    }

    private @Nullable Player nearestPlayer(@NotNull Entity entity, double maxDistance) {
        if (mc.level == null) return null;

        Player nearest = null;
        double best = maxDistance * maxDistance;
        for (Player player : mc.level.players()) {
            double distance = player.distanceToSqr(entity);
            if (distance <= best) {
                best = distance;
                nearest = player;
            }
        }
        return nearest;
    }

    private void flushPulls(boolean force) {
        // A swing still waiting for its item check may be the one that explains a pending drop.
        if (!force && !pendingItemSwings.isEmpty()) return;
        if (force) {
            // No time left to see the item: keep them as weak candidates for the last drops.
            for (PendingItemSwing pending : pendingItemSwings) {
                attributor.onSwing(pending.name(), false, isRendWeapon(pending.player().getMainHandItem()),
                        pending.timeMs(), pending.tick());
            }
            pendingItemSwings.clear();
        }

        if (!attributor.hasPending()) {
            attributor.poll(nowMs(), serverTick, false);
            return;
        }

        for (RendPullAttributor.Pull pull : attributor.poll(nowMs(), serverTick, force)) {
            List<String> pullers = new ArrayList<>(pull.pullers());
            if (pull.incomplete()) pullers.add(UNKNOWN_PULLER);
            sendPullMessage(pullers, pull.healthDiff(), pull.elapsedSeconds());
            // Player stats: the run recorder keeps the credited pullers (not the unknown one) with the time in phase 4.
            net.iqaddons.mod.runs.RunRecorder.INSTANCE.recordPull(pull.pullers(), pull.elapsedSeconds());
            String rejectedLog = rejectedNear(pull.timeMs());
            log.info("[Rend] credited={} {}{}", pull.pullers(), pull.debug(),
                    rejectedLog.isEmpty() ? "" : " rejected=" + rejectedLog);
            log.info("[Rend] signals {}", signalsNear(pull.timeMs()));
        }
    }

    private void sendPullMessage(@NotNull List<String> pullers, float diff, double timeSeconds) {
        if (!PhaseFourConfig.rendDamageAlert) return;
        String who = pullers.isEmpty() || !isPlayerTracking() ? "§f" + UNKNOWN_PULLER : "§b" + joinNames(pullers);
        MessageUtil.INFO.sendMessage("%s §fpulled for %s%s §fdamage at §a%.2fs§f."
                .formatted(who, getDamageColor(diff), formatDamage(diff * DAMAGE_MULTIPLIER), timeSeconds)
        );
    }

    private void resetState() {
        lastKuudraHealth = BOSS_HEALTH_CAP - 1f;
        finalCheckProcessed = false;
        hasLocalSwing = false;
        lastLocalSwingMs = 0L;
        lastRendBowSeen.clear();
        rejectedSwings.clear();
        pendingItemSwings.clear();
        attributor.reset();
        holdingBone.clear();
        seenBoneStands.clear();
        signals.clear();
        seenTags.clear();
        lastHeldItem.clear();
    }

    private @Nullable LivingEntity currentKuudra() {
        if (currentContext().bossInfo().bossEntity() instanceof LivingEntity boss && boss.isAlive()) {
            return boss;
        }
        return KuudraLocationUtil.findKuudra().orElse(null);
    }

    private float currentKuudraHealth() {
        LivingEntity kuudra = currentKuudra();
        return kuudra != null ? Math.max(0f, kuudra.getHealth()) : 0f;
    }

    private long estimatePingMs() {
        long average = ServerUtils.getAveragePing().toMillis();
        if (average > 0) return average;

        if (mc.player == null || mc.getConnection() == null) return 0;
        PlayerInfo info = mc.getConnection().getPlayerInfo(mc.player.getUUID());
        return info != null ? Math.max(0, info.getLatency()) : 0;
    }

    private double getBossPhaseSeconds() {
        return stateManager.getPhaseDuration(KuudraPhase.BOSS)
                .map(d -> d.toMillis() / 1000.0)
                .orElseGet(() -> currentContext().phaseDuration().toMillis() / 1000.0);
    }

    private static boolean isPlayerTracking() {
        return PhaseFourConfig.rendDamageTracking == PhaseFourConfig.RendDamageTracking.INDIVIDUAL;
    }

    private static boolean isBonemerang(@NotNull ItemStack stack) {
        return stack.is(Items.BONE) || stack.is(Items.GHAST_TEAR);
    }

    /**
     * Rend is a bow enchant, and the Bonemerang counts as a bow: players pull with either the
     * Terminator or the Bonemerang itself. A Bonemerang always counts. For bows, when the lore is
     * visible (always for us, sometimes for teammates) one without Rend is rejected; with no lore the
     * item type alone is enough.
     */
    private static boolean isRendWeapon(@NotNull ItemStack stack) {
        if (!stack.is(Items.BOW) && !stack.is(Items.BONE)) return false;
        String name = stack.getHoverName().getString();
        // Teammates' Bonemerang lore does not always show Rend, and bone pullers are real pullers.
        if (stack.is(Items.BONE) && BONEMERANG_PATTERN.matcher(name).find()) return true;
        if (REND_PATTERN.matcher(name).find()) return true;

        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null || lore.lines().isEmpty()) return true;
        for (Component line : lore.lines()) {
            if (REND_PATTERN.matcher(line.getString()).find()) return true;
        }
        return false;
    }

    private static long nowMs() {
        return System.nanoTime() / 1_000_000L;
    }

    private static @NotNull String joinNames(@NotNull List<String> names) {
        if (names.size() == 1) return names.getFirst();
        return String.join("§f, §b", names.subList(0, names.size() - 1)) + " §fand §b" + names.getLast();
    }

    private @NotNull String formatDamage(float number) {
        if (number >= 1_000_000f) return String.format("%.2fM", number / 1_000_000f);
        if (number >= 1_000f) return String.format("%.2fK", number / 1_000f);
        return String.format("%.0f", number);
    }

    @Contract(pure = true)
    private @NotNull String getDamageColor(float damage) {
        if (damage <= 4166f) return "§c";
        if (damage <= 7291f) return "§e";
        return "§a";
    }
}
